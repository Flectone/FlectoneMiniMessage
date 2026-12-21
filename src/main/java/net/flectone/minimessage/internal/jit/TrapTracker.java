package net.flectone.minimessage.internal.jit;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Lock-free trap counter and per-{@link TrapReason} sliding window store owned by {@link TemplateProfile}.
 */
final class TrapTracker {

    private final AtomicInteger totalTraps = new AtomicInteger();
    private final AtomicReferenceArray<@Nullable TrapWindow> windows =
            new AtomicReferenceArray<>(TrapReason.values().length);

    int totalTraps() {
        return totalTraps.get();
    }

    @NonNull TrapWindow record(@NonNull TrapReason reason, long nowFast) {
        totalTraps.incrementAndGet();
        return windows.updateAndGet(reason.ordinal(), prev -> TrapPolicy.advanceWindow(prev, nowFast));
    }

}
