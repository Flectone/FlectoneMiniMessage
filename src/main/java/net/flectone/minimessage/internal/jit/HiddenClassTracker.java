package net.flectone.minimessage.internal.jit;

import org.jspecify.annotations.NonNull;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks GC-unloadable hidden {@link JitRunner} classes via {@link WeakReference} + {@link ReferenceQueue}
 * to enforce {@code jitMaxActiveClasses}.
 *
 * <p>Deriving active count directly from {@link #liveRefs} guarantees a single source of truth
 * and eliminates negative-count underflows between concurrent {@link #drainRetired()} and {@link #clear()}.</p>
 */
final class HiddenClassTracker {

    private final ReferenceQueue<JitRunner> retiredRunners = new ReferenceQueue<>();
    private final Set<WeakReference<JitRunner>> liveRefs = ConcurrentHashMap.newKeySet();

    void drainRetired() {
        Reference<? extends JitRunner> ref;

        while ((ref = retiredRunners.poll()) != null) {
            liveRefs.remove(ref);
        }
    }

    int activeCount() {
        drainRetired();
        return liveRefs.size();
    }

    int register(@NonNull JitRunner runner) {
        liveRefs.add(new WeakReference<>(runner, retiredRunners));
        return liveRefs.size();
    }

    void clear() {
        liveRefs.clear();
        drainRetired();
    }

}
