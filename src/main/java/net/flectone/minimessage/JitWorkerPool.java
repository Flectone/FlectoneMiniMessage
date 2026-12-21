package net.flectone.minimessage;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Single-thread idle-expiring background worker pool for JIT compilation backed by a standard
 * {@link ThreadPoolExecutor} with {@link ThreadPoolExecutor#allowCoreThreadTimeOut(boolean) allowCoreThreadTimeOut(true)}.
 *
 * <p>Guarantees at most one active compiler thread at a time with strict JMM happens-before handoff
 * across idle thread exits and respawns (protecting worker-confined Janino state with zero locks).</p>
 */
final class JitWorkerPool {

    private final ArrayBlockingQueue<Runnable> queue;
    private final ThreadPoolExecutor executor;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    JitWorkerPool(int queueCapacity, long idleTimeoutSeconds) {
        this.queue = new ArrayBlockingQueue<>(queueCapacity);
        ThreadFactory factory = runnable -> {
            Thread worker = Thread.ofPlatform()
                    .daemon(true)
                    .name("flectone-mm-jit")
                    .unstarted(runnable);
            worker.setUncaughtExceptionHandler((t, e) -> {
                // Never propagate background JIT errors
            });
            return worker;
        };
        this.executor = new ThreadPoolExecutor(
                1,
                1,
                idleTimeoutSeconds,
                TimeUnit.SECONDS,
                this.queue,
                factory,
                new ThreadPoolExecutor.AbortPolicy()
        );
        this.executor.allowCoreThreadTimeOut(true);
    }

    boolean isClosed() {
        return closed.get();
    }

    boolean isWorkerAlive() {
        return !closed.get() && executor.getPoolSize() > 0;
    }

    boolean submit(@NonNull CancellableTask task) {
        if (closed.get()) {
            task.onCancel();
            return false;
        }
        try {
            executor.execute(task);
            return true;
        } catch (RejectedExecutionException ignored) {
            task.onCancel();
            return false;
        }
    }

    void awaitIdle(long timeoutMs) {
        if (closed.get() || (executor.getPoolSize() == 0 && queue.isEmpty())) {
            return;
        }
        Future<?> barrier;
        try {
            barrier = executor.submit(() -> {
            });
        } catch (RejectedExecutionException ignored) {
            return;
        }
        try {
            barrier.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (TimeoutException | ExecutionException | CancellationException ignored) {
        }
    }

    void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        List<Runnable> dropped = executor.shutdownNow();
        for (Runnable r : dropped) {
            if (r instanceof CancellableTask task) {
                task.onCancel();
            } else if (r instanceof Future<?> future) {
                future.cancel(false);
            }
        }
        try {
            executor.awaitTermination(2000L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static final class CancellableTask implements Runnable {

        private final @NonNull Runnable body;
        private final @Nullable Runnable cancelCallback;

        CancellableTask(@NonNull Runnable body, @Nullable Runnable cancelCallback) {
            this.body = body;
            this.cancelCallback = cancelCallback;
        }

        @Override
        public void run() {
            try {
                body.run();
            } catch (Throwable ignored) {
                // Keep background compiler alive regardless of any single template failure
            }
        }

        void onCancel() {
            if (cancelCallback != null) {
                cancelCallback.run();
            }
        }

    }

}
