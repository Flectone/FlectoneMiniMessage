package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.internal.template.CompiledTag.ClickTag;
import net.flectone.minimessage.internal.template.CompiledTag.GradientTag;
import net.flectone.minimessage.internal.template.CompiledTag.HoverTag;
import net.flectone.minimessage.internal.template.CompiledTag.InvalidTag;
import net.flectone.minimessage.internal.template.CompiledTag.RainbowTag;
import net.flectone.minimessage.internal.template.TemplateAst;
import net.flectone.minimessage.internal.template.TemplateOp;
import net.flectone.minimessage.internal.template.TemplateOp.CloseTagOp;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import org.jspecify.annotations.NonNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure single-pass static analyzer over {@link TemplateAst} producing {@link TemplateMetadata}.
 */
final class TemplateAnalyzer {

    private static final String[] EMPTY_STRINGS = new String[0];
    private static final StandardTag[] EMPTY_STD_TAGS = new StandardTag[0];

    private TemplateAnalyzer() {
    }

    static @NonNull TemplateMetadata analyze(@NonNull TemplateAst ast) {
        Accumulator acc = new Accumulator();
        walk(ast.ops(), acc);
        return acc.toMetadata();
    }

    private static void walk(@NonNull List<TemplateOp> ops, @NonNull Accumulator acc) {
        acc.addOps(ops.size());

        for (TemplateOp op : ops) {
            if (op instanceof OpenTagOp open) {
                acc.recordOpenTag(open);

                if (open.compiled() instanceof HoverTag hover && hover.staticStyle() == null) {
                    walk(hover.ast().ops(), acc);
                }
            } else if (op instanceof CloseTagOp close) {
                acc.recordCloseTag(close);
            }
        }
    }

    private static final class Accumulator {

        private int siteCount;
        private int totalOpCount;
        private int requiredStandardMask;
        private boolean staticallyStandardOnly = true;
        private boolean hasRunCommandClick;
        private boolean hasColorizerTag;
        private boolean hasStrayCloseSensitiveTags;
        private boolean hasUnquotedNestedArgs;
        private boolean hasStrayCustomClose;
        private final Map<String, StandardTag> stdEntries = new LinkedHashMap<>(4);

        private void addOps(int count) {
            totalOpCount += count;
        }

        private void recordOpenTag(@NonNull OpenTagOp open) {
            siteCount++;

            if (open.unquotedDynamicArgMask() != 0) {
                hasUnquotedNestedArgs = true;
            }

            if (open.standardTag() != null) {
                requiredStandardMask |= StandardTagIndex.bit(open.standardTag());
                stdEntries.putIfAbsent(open.name(), open.standardTag());
            }

            if (open.compiled() == null || open.compiled() instanceof InvalidTag) {
                staticallyStandardOnly = false;
            } else if (open.compiled() instanceof ClickTag click) {
                if ("run_command".equals(click.action())) {
                    hasRunCommandClick = true;
                }

                if (click.dynamicValue()) {
                    staticallyStandardOnly = false;
                }
            } else if (open.compiled() instanceof GradientTag || open.compiled() instanceof RainbowTag) {
                hasColorizerTag = true;
            }
        }

        private void recordCloseTag(@NonNull CloseTagOp close) {
            if (close.standardTag() != null) {
                requiredStandardMask |= StandardTagIndex.bit(close.standardTag());
                stdEntries.putIfAbsent(close.name(), close.standardTag());

                if (close.standardTag() == StandardTag.NEWLINE) {
                    hasStrayCloseSensitiveTags = true;
                }
            } else {
                staticallyStandardOnly = false;
                hasStrayCloseSensitiveTags = true;
                hasStrayCustomClose = true;
            }
        }

        private @NonNull TemplateMetadata toMetadata() {
            String[] reqNames;
            StandardTag[] reqTags;

            if (stdEntries.isEmpty()) {
                reqNames = EMPTY_STRINGS;
                reqTags = EMPTY_STD_TAGS;
            } else {
                reqNames = new String[stdEntries.size()];
                reqTags = new StandardTag[stdEntries.size()];
                int i = 0;

                for (Map.Entry<String, StandardTag> entry : stdEntries.entrySet()) {
                    reqNames[i] = entry.getKey();
                    reqTags[i] = entry.getValue();
                    i++;
                }
            }

            return new TemplateMetadata(
                    requiredStandardMask,
                    reqNames,
                    reqTags,
                    staticallyStandardOnly,
                    hasRunCommandClick,
                    hasColorizerTag,
                    hasStrayCloseSensitiveTags,
                    hasUnquotedNestedArgs,
                    hasStrayCustomClose,
                    siteCount,
                    totalOpCount
            );
        }

    }

}
