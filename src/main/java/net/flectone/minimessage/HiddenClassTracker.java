package net.flectone.minimessage;

import org.jspecify.annotations.NonNull;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tracks GC-unloadable hidden {@link JitRunner} classes via {@link WeakReference} + {@link ReferenceQueue}
 * to enforce {@link FlectoneMiniMessageProperties#jitMaxActiveClasses()}.
 */
final class HiddenClassTracker {

    private final AtomicInteger activeClasses = new AtomicInteger(0);
    private final ReferenceQueue<JitRunner> retiredRunners = new ReferenceQueue<>();
    private final Set<WeakReference<JitRunner>> liveRefs = ConcurrentHashMap.newKeySet();

    void drainRetired() {
        Reference<? extends JitRunner> ref;
        while ((ref = retiredRunners.poll()) != null) {
            if (liveRefs.remove(ref)) {
                activeClasses.decrementAndGet();
            }
        }
    }

    int activeCount() {
        drainRetired();
        return activeClasses.get();
    }

    int register(@NonNull JitRunner runner) {
        liveRefs.add(new WeakReference<>(runner, retiredRunners));
        return activeClasses.incrementAndGet();
    }

    void clear() {
        liveRefs.clear();
        drainRetired();
        activeClasses.set(0);
    }

}
