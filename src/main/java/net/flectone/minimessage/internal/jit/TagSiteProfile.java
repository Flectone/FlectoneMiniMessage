package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.template.TemplateOp;
import net.kyori.adventure.text.Component;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Lock-free per-site observation cell delegating all lattice joins to {@link SiteStateLattice}
 * and {@link PreProcessClassifier}.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public final class TagSiteProfile {

    private final AtomicReference<SiteState> state = new AtomicReference<>(SiteState.NONE);
    private final AtomicBoolean clickArgHadPreProcess = new AtomicBoolean(false);
    private final AtomicBoolean standardTagWasShadowed = new AtomicBoolean(false);

    @NonNull SiteState snapshot() {
        return state.get();
    }

    boolean clickArgHadPreProcess() {
        return clickArgHadPreProcess.get();
    }

    boolean standardTagWasShadowed() {
        return standardTagWasShadowed.get();
    }

    public void recordStandard() {
        SiteKind k = state.get().kind();
        if (k == SiteKind.STANDARD || k == SiteKind.POLY) return;
        state.updateAndGet(SiteStateLattice::joinStandard);
    }

    public void recordStandardShadowed() {
        standardTagWasShadowed.set(true);
    }

    public void recordInsertingLeaf() {
        SiteKind k = state.get().kind();
        if (k == SiteKind.INSERTING_LEAF || k == SiteKind.FLEX_LEAF || k == SiteKind.FLEX_CONTAINER || k == SiteKind.POLY) {
            return;
        }
        state.updateAndGet(SiteStateLattice::joinInsertingLeaf);
    }

    public void recordInsertingContainer() {
        SiteKind k = state.get().kind();
        if (k == SiteKind.INSERTING_CONTAINER || k == SiteKind.FLEX_CONTAINER || k == SiteKind.POLY) {
            return;
        }
        state.updateAndGet(SiteStateLattice::joinInsertingContainer);
    }

    public void observePreProcess(@NonNull String value,
                                  @Nullable Component innerPlain,
                                  @NonNull List<TemplateOp> innerOps) {
        if (state.get().kind() == SiteKind.POLY) return;
        state.updateAndGet(cur -> PreProcessClassifier.classifyAndJoin(cur, value, innerPlain, innerOps));
    }

    public void recordUnresolved() {
        SiteKind k = state.get().kind();
        if (k == SiteKind.UNRESOLVED || k == SiteKind.FLEX_LEAF || k == SiteKind.FLEX_CONTAINER || k == SiteKind.POLY) {
            return;
        }
        state.updateAndGet(SiteStateLattice::joinUnresolved);
    }

    public void recordPoly() {
        if (state.get().kind() == SiteKind.POLY) return;
        state.set(SiteState.POLY);
    }

    public void recordClickArgPreProcessed() {
        clickArgHadPreProcess.set(true);
    }

}
