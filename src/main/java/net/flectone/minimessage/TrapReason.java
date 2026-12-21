package net.flectone.minimessage;

/**
 * Deoptimization trap reasons recorded when a speculative guard in compiled bytecode fails.
 */
enum TrapReason {

    STATIC_GUARD_FAILED(TemplateProfile.POISON_STATIC_CONST, 3, true),
    OPTIONS_HOOKS_PRESENT(TemplateProfile.POISON_OPTIONS_DEFAULT, 3, true),
    STANDARD_TAG_SHADOWED(TemplateProfile.POISON_STANDARD_OWNERSHIP, 3, true),
    TAG_KIND_MISMATCH(TemplateProfile.POISON_TAG_SPECULATION, 2, false),
    PREPROCESS_VALUE_CHANGED(TemplateProfile.POISON_PREPROCESS_CONST, 2, false),
    PREPROCESS_STRUCTURE_CHANGED(TemplateProfile.POISON_PREPROCESS_STYLE, 2, false),
    CLICK_ARG_PREPROCESS(TemplateProfile.POISON_STATIC_CLICK_ARG, 2, false),
    FALLBACK_GUARD_FAILED(TemplateProfile.POISON_FALLBACK_DIRECT, 2, true);

    final int poisonBit;
    final int poisonThreshold;
    final boolean ratioGated;

    TrapReason(int poisonBit, int poisonThreshold, boolean ratioGated) {
        this.poisonBit = poisonBit;
        this.poisonThreshold = poisonThreshold;
        this.ratioGated = ratioGated;
    }

}
