package net.flectone.minimessage;

import net.flectone.minimessage.CompiledTemplate.CloseTagOp;
import net.flectone.minimessage.CompiledTemplate.HoverTag;
import net.flectone.minimessage.CompiledTemplate.InvalidTag;
import net.flectone.minimessage.CompiledTemplate.LiteralOp;
import net.flectone.minimessage.CompiledTemplate.OpenTagOp;
import net.flectone.minimessage.CompiledTemplate.TemplateOp;
import net.flectone.minimessage.TemplateProfile.TagSiteProfile;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Produces strictly anonymized structural signatures ("shapes") for templates that deoptimize
 * or fall back to Adventure.
 *
 * <p><strong>Zero-PII invariant:</strong> output strings are assembled exclusively from hardcoded
 * ASCII token codes and {@link net.flectone.minimessage.tag.StandardTag} enum names. No literal
 * text, custom tag names, arguments, or placeholder values are ever copied into a shape.</p>
 */
final class TemplateShape {

    private static final int MAX_SHAPE_CHARS = 96;
    private static final int MAX_HOVER_DEPTH = 2;

    private TemplateShape() {
    }

    static @NonNull String describe(@NonNull CompiledTemplate template, @Nullable TemplateProfile profile) {
        if (template.plainComponent() != null) {
            return "PLAIN";
        }
        StringBuilder sb = new StringBuilder(64);
        appendOps(template.ops(), profile, 0, sb);
        return sb.isEmpty() ? "EMPTY" : sb.toString();
    }

    private static void appendOps(@NonNull List<TemplateOp> ops,
                                  @Nullable TemplateProfile profile,
                                  int depth,
                                  @NonNull StringBuilder out) {
        String prevToken = null;
        int repeatCount = 0;

        for (TemplateOp op : ops) {
            if (out.length() >= MAX_SHAPE_CHARS) {
                flushRepeat(out, repeatCount);
                if (!out.toString().endsWith("+...")) {
                    out.append("+...");
                }
                return;
            }

            String token = describeOp(op, profile, depth);
            if (token == null) continue;

            if (token.equals(prevToken)) {
                repeatCount++;
                continue;
            }

            flushRepeat(out, repeatCount);
            repeatCount = 0;

            if (!out.isEmpty() && out.charAt(out.length() - 1) != '(') {
                out.append('+');
            }
            if (out.length() + token.length() > MAX_SHAPE_CHARS) {
                out.append("...");
                return;
            }
            out.append(token);
            prevToken = token;
        }

        flushRepeat(out, repeatCount);
    }

    private static void flushRepeat(@NonNull StringBuilder out, int repeatCount) {
        if (repeatCount > 0) {
            out.append('x').append(repeatCount + 1);
        }
    }

    private static @Nullable String describeOp(@NonNull TemplateOp op,
                                               @Nullable TemplateProfile profile,
                                               int depth) {
        if (op instanceof LiteralOp lit) {
            return hasUnclosedAngle(lit.text()) ? "LIT_LT" : null;
        }

        if (op instanceof CloseTagOp close) {
            return close.standardTag() != null
                    ? "/S:" + close.standardTag().name()
                    : "/C";
        }

        OpenTagOp open = (OpenTagOp) op;
        StringBuilder tok = new StringBuilder(24);
        if (open.standardTag != null) {
            tok.append("S:").append(open.standardTag.name());
            if (open.compiled instanceof InvalidTag) {
                tok.append(":INV");
            } else if (open.compiled instanceof HoverTag hover && hover.staticStyle() == null && depth < MAX_HOVER_DEPTH) {
                tok.append('(');
                appendOps(hover.template().ops(), profile, depth + 1, tok);
                tok.append(')');
            }
        } else {
            tok.append("C:").append(siteKindCode(profile, open.siteIndex()));
        }

        if (open.unquotedDynamicArgMask != 0) {
            tok.append(":UNQ");
        } else if (open.hasDynamicArgs && !(open.compiled instanceof HoverTag)) {
            tok.append(":DYN");
        }
        if (open.selfClosing) {
            tok.append(":SC");
        }

        return tok.toString();
    }

    private static @NonNull String siteKindCode(@Nullable TemplateProfile profile, int siteIndex) {
        if (profile == null) return "UNK";
        TagSiteProfile site = profile.site(siteIndex);
        if (site == null) return "UNK";
        return switch (site.snapshot().kind()) {
            case TagSiteProfile.KIND_STANDARD -> "STD";
            case TagSiteProfile.KIND_INSERTING_LEAF -> "LEAF";
            case TagSiteProfile.KIND_INSERTING_CONTAINER -> "CONT";
            case TagSiteProfile.KIND_PREPROCESS_PLAIN -> "PP_TXT";
            case TagSiteProfile.KIND_PREPROCESS_CONST_STYLE -> "PP_STY";
            case TagSiteProfile.KIND_PREPROCESS_CONST_GRADIENT -> "PP_GRD";
            case TagSiteProfile.KIND_PREPROCESS_VAR_FRAME -> "PP_VAR";
            case TagSiteProfile.KIND_UNRESOLVED -> "UNRES";
            case TagSiteProfile.KIND_FLEX_LEAF -> "FLEX_L";
            case TagSiteProfile.KIND_FLEX_CONTAINER -> "FLEX_C";
            case TagSiteProfile.KIND_POLY -> "POLY";
            default -> "UNK";
        };
    }

    private static boolean hasUnclosedAngle(@NonNull String text) {
        int len = text.length();
        for (int i = len - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '>') return false;
            if (c == '<') return i + 1 == len || text.charAt(i + 1) != ' ';
        }
        return false;
    }

}
