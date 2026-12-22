package net.flectone.minimessage.internal.jit;

import lombok.RequiredArgsConstructor;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.kyori.adventure.text.minimessage.tag.Tag;
import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * Encapsulated local emission cursor shared among domain-specific emitters during a single
 * {@link DynamicRunnerEmitter#emit} invocation.
 */
@RequiredArgsConstructor
final class EmitContext {

    private final @NonNull ConstPoolBuilder pool;
    private final @NonNull StringBuilder out;
    private final int kTmpl;
    private int varSeq;
    private boolean usesResolver;

    int addConst(@NonNull String typeName, @NonNull Object value) {
        return pool.add(typeName, value);
    }

    @NonNull String constRef(@NonNull String typeName, @NonNull Object value) {
        return "K" + pool.add(typeName, value);
    }

    boolean usesResolver() {
        return usesResolver;
    }

    void markUsesResolver() {
        usesResolver = true;
    }

    @NonNull StringBuilder out() {
        return out;
    }

    @NonNull String nextVar(@NonNull String prefix) {
        return prefix + (varSeq++);
    }

    void emitTrap(@NonNull String reasonName) {
        out.append("      return JitGuards.trap(host, K").append(kTmpl)
                .append(", extraResolver, options, TrapReason.").append(reasonName).append(");\n");
    }

    void emitTrapIfSentinel(@NonNull String compVar, @NonNull String reasonName) {
        out.append("      if (JitSlotEvaluator.isTrap(").append(compVar).append(")) {\n");
        emitTrap(reasonName);
        out.append("      }\n");
    }

    @NonNull String emitResolveOpenTag(@NonNull OpenTagOp op) {
        usesResolver = true;
        String tagVar = nextVar("t");

        if (op.hasDynamicArgs()) {
            String kOp = constRef(GeneratedTypes.TYPE_OPEN_TAG_OP, op);
            out.append("      final Tag ").append(tagVar)
                    .append(" = JitTagResolver.resolveDynamicArgs(host, extraResolver, ").append(kOp).append(");\n");
            return tagVar;
        }

        String kName = constRef("String", op.name());
        List<Tag.Argument> staticArgs = op.staticArgs();
        if (staticArgs.isEmpty()) {
            out.append("      final Tag ").append(tagVar)
                    .append(" = JitTagResolver.resolveZeroArg(host, extraResolver, ").append(kName).append(");\n");
        } else if (staticArgs.size() == 1) {
            String kArg0 = constRef(GeneratedTypes.TYPE_TAG_ARGUMENT, staticArgs.getFirst());
            out.append("      final Tag ").append(tagVar)
                    .append(" = JitTagResolver.resolveOneArg(host, extraResolver, ").append(kName)
                    .append(", ").append(kArg0).append(");\n");
        } else {
            String kArgs = constRef("List", staticArgs);
            out.append("      final Tag ").append(tagVar)
                    .append(" = JitTagResolver.resolveStaticArgs(host, extraResolver, ").append(kName)
                    .append(", ").append(kArgs).append(");\n");
        }

        return tagVar;
    }

    void emitChildVarArgs(@NonNull List<String> childVars) {
        for (String cv : childVars) {
            out.append(", ").append(cv);
        }
    }

}
