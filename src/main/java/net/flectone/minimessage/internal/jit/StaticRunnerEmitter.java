package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.CompiledTemplate;
import net.kyori.adventure.text.Component;
import org.jspecify.annotations.NonNull;

/**
 * Pure Java source emitter for Tier 2 static constant-folded runners.
 */
final class StaticRunnerEmitter {

    private StaticRunnerEmitter() {
    }

    static @NonNull GeneratedSource emit(@NonNull String className,
                                         @NonNull Component prebuilt,
                                         @NonNull CompiledTemplate template,
                                         @NonNull TemplateProfile profile,
                                         @NonNull ProfileSnapshot snapshot) {
        TemplateMetadata meta = snapshot.metadata();
        ConstPoolBuilder pool = new ConstPoolBuilder();
        int kResult = pool.add("Component", prebuilt);
        int kTmpl = pool.add("CompiledTemplate", template);
        int kProf = pool.add("TemplateProfile", profile);
        int kStdNames = meta.requiredStandardMask() != 0 ? pool.add("String[]", meta.requiredStandardNames()) : -1;
        int kStdTags = meta.requiredStandardMask() != 0 ? pool.add("StandardTag[]", meta.requiredStandardTags()) : -1;

        StringBuilder src = new StringBuilder(768);
        src.append("package ").append(GeneratedTypes.RUNTIME_PACKAGE).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_COMPILED_TEMPLATE).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_RENDER_OPTIONS).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_STANDARD_TAG).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_COMPONENT).append(";\n");
        src.append("import ").append(GeneratedTypes.IMPORT_TAG_RESOLVER).append(";\n");
        src.append("import java.lang.invoke.MethodHandles;\n");
        src.append("public final class ").append(className).append(" implements JitRunner {\n");
        pool.emitDeclarations(src);
        src.append("  public Component render(JitHost host, TagResolver extraResolver, RenderOptions options) {\n");

        if (meta.hasColorizerTag()) {
            src.append("    if (options.preserveOpenColorTags()) {\n");
            src.append("      return JitGuards.trap(host, K").append(kTmpl)
                    .append(", extraResolver, options, TrapReason.OPTIONS_HOOKS_PRESENT);\n");
            src.append("    }\n");
        }

        if (meta.requiredStandardMask() != 0) {
            src.append("    if (!JitGuards.checkStandardTags(host, extraResolver, ")
                    .append(meta.requiredStandardMask()).append(", K").append(kStdNames)
                    .append(", K").append(kStdTags).append(")) {\n");
            src.append("      return JitGuards.trap(host, K").append(kTmpl)
                    .append(", extraResolver, options, TrapReason.STATIC_GUARD_FAILED);\n");
            src.append("    }\n");
        }

        src.append("    K").append(kProf).append(".recordFastExecution();\n");
        src.append("    host.recordTier2StaticRender();\n");
        src.append("    return K").append(kResult).append(";\n");
        src.append("  }\n");
        src.append("  public JitTier tier() { return JitTier.TIER2_SPECULATIVE; }\n");
        src.append("}\n");

        return new GeneratedSource(className, src.toString(), pool.toArray());
    }

}
