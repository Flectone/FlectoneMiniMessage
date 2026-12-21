package net.flectone.minimessage.internal.jit;

/**
 * Immutable descriptor of side effects to perform outside the CAS loop after recording a trap.
 */
record TrapOutcome(
        boolean poisonedNow,
        boolean deoptTier2ToTier1,
        boolean deoptToPermanent,
        boolean tier1Bailout,
        boolean needsConservativeRecompile
) {

    static final TrapOutcome NONE = new TrapOutcome(false, false, false, false, false);
    static final TrapOutcome TIER1_BAILOUT = new TrapOutcome(false, false, true, true, false);

}
