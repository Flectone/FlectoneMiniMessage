package net.flectone.minimessage.internal.template;

import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.PreProcess;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.function.Function;

/**
 * Stateless {@link PreProcess} argument string expander shared by Tier 0 ({@code TemplateRenderer})
 * and JIT dynamic argument resolution, avoiding per-argument renderer allocations.
 *
 * <p>Internal API — not part of the public contract.</p>
 */
public final class PreProcessArgExpander {

    @FunctionalInterface
    public interface FallbackSink {
        void report(@NonNull FallbackCause cause);
    }

    private PreProcessArgExpander() {
    }

    /**
     * Resolves a single argument of {@code op}, honoring the single-tag {@link PreProcess} fast path
     * and falling back to full quoted/unquoted expansion when needed.
     */
    public static @Nullable String resolveOpArgument(@NonNull OpenTagOp op,
                                                     int argIndex,
                                                     @NonNull TagResolver resolver,
                                                     int fastTagsMask,
                                                     @NonNull Context context,
                                                     @NonNull Function<String, TemplateAst> astLookup,
                                                     int maxPreProcessDepth,
                                                     @Nullable FallbackSink fallbackSink) {
        String rawArg = op.arguments().get(argIndex);
        if (rawArg.indexOf('<') < 0) return rawArg;

        boolean unquoted = (op.unquotedDynamicArgMask() & (1 << argIndex)) != 0;
        boolean isLastArg = argIndex == op.arguments().size() - 1;

        String singleName = op.singleDynamicArgTagName(argIndex);
        if (singleName != null) {
            StandardTag std = StandardTagIndex.tagForName(singleName);
            if (std != null && (fastTagsMask & StandardTagIndex.bit(std)) != 0) {
                if (unquoted) {
                    report(fallbackSink, FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                    return null;
                }

                return rawArg;
            }

            if (!resolver.has(singleName)) {
                if (unquoted) {
                    report(fallbackSink, FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                    return null;
                }

                return rawArg;
            }

            Tag tag = resolveZeroArg(singleName, resolver, context, fallbackSink);
            if (tag instanceof PreProcess preProcess) {
                String val = preProcess.value();
                if (val.indexOf('<') < 0) {
                    if (unquoted && !TemplateSyntaxSupport.isSafeUnquotedPreProcessValue(val, isLastArg)) {
                        report(fallbackSink, FallbackCause.UNQUOTED_NESTED_UNSAFE_VALUE);
                        return null;
                    }

                    return val;
                }
            } else {
                if (unquoted) {
                    report(fallbackSink, FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                    return null;
                }

                return rawArg;
            }
        }

        if (unquoted) {
            return expandUnquoted(rawArg, isLastArg, resolver, fastTagsMask, context, astLookup, maxPreProcessDepth, fallbackSink);
        }

        return expandQuoted(rawArg, resolver, fastTagsMask, context, astLookup, maxPreProcessDepth, fallbackSink);
    }

    public static @NonNull String expandQuoted(@NonNull String value,
                                               @NonNull TagResolver resolver,
                                               int fastTagsMask,
                                               @NonNull Context context,
                                               @NonNull Function<String, TemplateAst> astLookup,
                                               int maxPreProcessDepth,
                                               @Nullable FallbackSink fallbackSink) {
        if (value.indexOf('<') < 0) return value;

        int maxDepth = Math.max(1, maxPreProcessDepth);
        String current = value;
        for (int pass = 0; pass < maxDepth && current.indexOf('<') >= 0; pass++) {
            String next = expandPass(current, false, false, resolver, fastTagsMask, context, astLookup, fallbackSink);
            if (next == null || next.equals(current)) break;
            current = next;
        }

        return current;
    }

    public static @Nullable String expandUnquoted(@NonNull String value,
                                                  boolean isLastArg,
                                                  @NonNull TagResolver resolver,
                                                  int fastTagsMask,
                                                  @NonNull Context context,
                                                  @NonNull Function<String, TemplateAst> astLookup,
                                                  int maxPreProcessDepth,
                                                  @Nullable FallbackSink fallbackSink) {
        if (value.indexOf('<') < 0) return value;

        int maxDepth = Math.max(1, maxPreProcessDepth);
        String current = value;
        for (int pass = 0; pass < maxDepth && current.indexOf('<') >= 0; pass++) {
            String next = expandPass(current, true, isLastArg, resolver, fastTagsMask, context, astLookup, fallbackSink);
            if (next == null) return null;
            if (next.equals(current)) break;
            current = next;
        }

        if (current.indexOf('<') >= 0 || current.indexOf('>') >= 0) {
            report(fallbackSink, FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
            return null;
        }

        return current;
    }

    private static @Nullable String expandPass(@NonNull String source,
                                               boolean unquoted,
                                               boolean isLastArg,
                                               @NonNull TagResolver resolver,
                                               int fastTagsMask,
                                               @NonNull Context context,
                                               @NonNull Function<String, TemplateAst> astLookup,
                                               @Nullable FallbackSink fallbackSink) {
        StringBuilder out = null;
        int lastCopy = 0;
        int len = source.length();

        for (int i = 0; i < len; i++) {
            char ch = source.charAt(i);
            if (ch == '\\' && i + 1 < len) {
                char next = source.charAt(i + 1);
                if (next == '<' || next == '\\') {
                    i++;
                    continue;
                }
            }

            if (ch != '<') continue;

            int tagEnd = TemplateSyntaxSupport.findSimpleTagEnd(source, i, len);
            if (tagEnd <= i + 1) {
                if (unquoted) {
                    report(fallbackSink, FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                    return null;
                }

                continue;
            }

            if (source.charAt(i + 1) == '/') {
                if (unquoted) {
                    report(fallbackSink, FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                    return null;
                }

                i = tagEnd;
                continue;
            }

            TemplateAst compiled = astLookup.apply(source.substring(i, tagEnd + 1));
            if (compiled.ops().size() != 1 || !(compiled.ops().getFirst() instanceof OpenTagOp open)) {
                if (unquoted) {
                    report(fallbackSink, FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                    return null;
                }

                i = tagEnd;
                continue;
            }

            Tag tag = resolvePreProcessOnly(open, resolver, fastTagsMask, context, fallbackSink);
            if (!(tag instanceof PreProcess preProcess)) {
                if (unquoted) {
                    report(fallbackSink, FallbackCause.UNQUOTED_NESTED_NON_PREPROCESS);
                    return null;
                }

                i = tagEnd;
                continue;
            }

            String replacement = preProcess.value();
            if (unquoted && !isSafeUnquotedExpansion(replacement, isLastArg && tagEnd == len - 1)) {
                report(fallbackSink, FallbackCause.UNQUOTED_NESTED_UNSAFE_VALUE);
                return null;
            }

            if (out == null) {
                out = new StringBuilder(len + 16);
            }

            out.append(source, lastCopy, i).append(replacement);
            lastCopy = tagEnd + 1;
            i = tagEnd;
        }

        if (out == null) return source;

        if (lastCopy < len) {
            out.append(source, lastCopy, len);
        }

        return out.toString();
    }

    private static boolean isSafeUnquotedExpansion(@NonNull String replacement, boolean isAtEndOfTag) {
        if (replacement.indexOf('<') < 0) {
            return TemplateSyntaxSupport.isSafeUnquotedPreProcessValue(replacement, isAtEndOfTag);
        }

        for (int k = 0; k < replacement.length(); k++) {
            char rc = replacement.charAt(k);
            if (rc == ':' || rc == '\'' || rc == '"' || rc == '\\') {
                return false;
            }
        }

        return !isAtEndOfTag || !replacement.endsWith("/");
    }

    private static @Nullable Tag resolveZeroArg(@NonNull String name,
                                                @NonNull TagResolver resolver,
                                                @NonNull Context context,
                                                @Nullable FallbackSink fallbackSink) {
        try {
            return resolver.resolve(name, ArgumentQueues.empty(), context);
        } catch (ParsingException ignored) {
            return null;
        } catch (ClassCastException ignored) {
            report(fallbackSink, FallbackCause.ARGUMENT_QUEUE_CLASS_CAST);
            return null;
        }
    }

    private static @Nullable Tag resolvePreProcessOnly(@NonNull OpenTagOp open,
                                                       @NonNull TagResolver resolver,
                                                       int fastTagsMask,
                                                       @NonNull Context context,
                                                       @Nullable FallbackSink fallbackSink) {
        if (open.standardTag() != null && (fastTagsMask & StandardTagIndex.bit(open.standardTag())) != 0) {
            return null;
        }

        if (!resolver.has(open.name())) {
            return null;
        }

        ArgumentQueue queue = ArgumentQueues.of(open.staticArgs());

        try {
            return resolver.resolve(open.name(), queue, context);
        } catch (ParsingException ignored) {
            return null;
        } catch (ClassCastException ignored) {
            report(fallbackSink, FallbackCause.ARGUMENT_QUEUE_CLASS_CAST);
            return null;
        }
    }

    private static void report(@Nullable FallbackSink sink, @NonNull FallbackCause cause) {
        if (sink != null) {
            sink.report(cause);
        }
    }

}
