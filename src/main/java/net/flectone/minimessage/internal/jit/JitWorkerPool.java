package net.flectone.minimessage.internal.jit;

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
import java.util.concurrent.locks.LockSupport;

/**
 * Single-thread idle-expiring background worker pool for JIT compilation backed by a standard
 * {@link ThreadPoolExecutor} with {@link ThreadPoolExecutor#allowCoreThreadTimeOut(boolean) allowCoreThreadTimeOut(true)}.
 *
 * <p>Guarantees at most one active compiler thread at a time with strict JMM happens-before handoff
 * across idle thread exits and respawns (protecting worker-confined Janino state with zero locks).</p>
 */
final class JitWorkerPool {

    private static final long FULL_QUEUE_BACKOFF_NANOS = TimeUnit.MILLISECONDS.toNanos(1L);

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
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, timeoutMs));
        while (!closed.get()) {
            if (executor.getPoolSize() == 0 && queue.isEmpty()) {
                return;
            }
            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0L) {
                return;
            }
            try {
                Future<?> barrier = executor.submit(() -> {
                });
                barrier.get(remainingNanos, TimeUnit.NANOSECONDS);
                return;
            } catch (RejectedExecutionException ignored) {
                if (closed.get()) {
                    return;
                }
                LockSupport.parkNanos(Math.min(remainingNanos, FULL_QUEUE_BACKOFF_NANOS));
                if (Thread.interrupted()) {
                    Thread.currentThread().interrupt();
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (TimeoutException | ExecutionException | CancellationException ignored) {
                return;
            }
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

    record CancellableTask(@NonNull Runnable body, @Nullable Runnable cancelCallback) implements Runnable {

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
