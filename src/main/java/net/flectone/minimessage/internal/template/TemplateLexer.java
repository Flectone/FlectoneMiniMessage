package net.flectone.minimessage.internal.template;

import net.flectone.minimessage.internal.template.TemplateOp.CloseTagOp;
import net.flectone.minimessage.internal.template.TemplateOp.LiteralOp;
import net.flectone.minimessage.internal.template.TemplateOp.OpenTagOp;
import net.flectone.minimessage.tag.StandardTag;
import net.flectone.minimessage.tag.StandardTagIndex;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Pure MiniMessage lexer and AST builder state machine.
 */
final class TemplateLexer {

    private enum LexState {
        NORMAL, TAG, QUOTED
    }

    private TemplateLexer() {
    }

    static @NonNull TemplateAst lex(@NonNull String source,
                                    int hoverDepth,
                                    int maxHoverCompileDepth,
                                    int[] nextSiteIndex,
                                    @NonNull Function<String, @Nullable TextColor> colorLookup) {
        if (source.isEmpty()) return TemplateAst.EMPTY;

        int firstOpen = source.indexOf('<');
        int firstBackslash = source.indexOf('\\');
        if (firstOpen < 0 && firstBackslash < 0) {
            return TemplateAst.of(source, Component.text(source), List.of(), Set.of());
        }

        boolean hasBackslash = firstBackslash >= 0;
        List<TemplateOp> ops = new ArrayList<>();
        StringBuilder literal = new StringBuilder();

        LexState state = LexState.NORMAL;
        boolean escaped = false;
        boolean hasUnmatchedQuoteInTag = false;
        int currentTokenEnd = 0;
        int marker = -1;
        char currentQuote = 0;

        int length = source.length();
        for (int i = hasBackslash ? 0 : firstOpen; i < length; i++) {
            if (!hasBackslash) {
                if (state == LexState.NORMAL) {
                    int nextOpen = source.indexOf('<', i);
                    if (nextOpen < 0) break;

                    marker = nextOpen;
                    hasUnmatchedQuoteInTag = false;
                    state = LexState.TAG;
                    i = nextOpen;
                    continue;
                }

                if (state == LexState.QUOTED) {
                    int closeQuote = source.indexOf(currentQuote, i);
                    if (closeQuote < 0 || closeQuote == length - 1) {
                        i = marker;
                        state = LexState.NORMAL;
                        hasUnmatchedQuoteInTag = false;
                        continue;
                    }

                    state = LexState.TAG;
                    i = closeQuote;
                    continue;
                }
            }

            char ch = source.charAt(i);

            if (escaped) {
                escaped = false;
                continue;
            }

            if (hasBackslash && ch == '\\' && i + 1 < length) {
                char next = source.charAt(i + 1);
                if (state == LexState.NORMAL && (next == '<' || next == '\\')) {
                    escaped = true;
                    continue;
                }
                if (state == LexState.QUOTED && (next == currentQuote || next == '\\')) {
                    escaped = true;
                    continue;
                }
                if (state == LexState.TAG && next == '<') {
                    escaped = true;
                    state = LexState.NORMAL;
                    hasUnmatchedQuoteInTag = false;
                    continue;
                }
            }

            if (state == LexState.NORMAL) {
                if (ch == '<') {
                    marker = i;
                    hasUnmatchedQuoteInTag = false;
                    state = LexState.TAG;
                }
            } else if (state == LexState.TAG) {
                if (ch == '>') {
                    if (i == marker + 1) {
                        state = LexState.NORMAL;
                        hasUnmatchedQuoteInTag = false;
                    } else {
                        currentTokenEnd = emitScannedTag(
                                source, currentTokenEnd, marker, i, true, hasBackslash,
                                hoverDepth, maxHoverCompileDepth, nextSiteIndex, colorLookup, literal, ops);
                        state = LexState.NORMAL;
                        hasUnmatchedQuoteInTag = false;
                    }
                } else if (ch == '<') {
                    int outerEnd = !hasUnmatchedQuoteInTag
                            ? TagArgumentParser.tryScanOuterTagWithNested(source, marker, i, length)
                            : -1;
                    if (outerEnd > i) {
                        currentTokenEnd = emitScannedTag(
                                source, currentTokenEnd, marker, outerEnd, false, hasBackslash,
                                hoverDepth, maxHoverCompileDepth, nextSiteIndex, colorLookup, literal, ops);
                        i = outerEnd;
                        state = LexState.NORMAL;
                        hasUnmatchedQuoteInTag = false;
                    } else {
                        marker = i;
                        hasUnmatchedQuoteInTag = false;
                    }
                } else if (ch == '\'' || ch == '"') {
                    if (source.indexOf(ch, i + 1) != -1) {
                        currentQuote = ch;
                        state = LexState.QUOTED;
                    } else {
                        hasUnmatchedQuoteInTag = true;
                    }
                }
            } else if (ch == currentQuote) {
                state = LexState.TAG;
            }

            if (i == length - 1 && state != LexState.NORMAL) {
                i = marker;
                state = LexState.NORMAL;
                escaped = false;
                hasUnmatchedQuoteInTag = false;
            }
        }

        if (currentTokenEnd < length) {
            TagArgumentParser.appendUnescapedText(source, currentTokenEnd, length, hasBackslash, literal);
        }

        if (ops.isEmpty()) {
            String text = literal.toString();
            Component component = text.isEmpty() ? Component.empty() : Component.text(text);
            return TemplateAst.of(source, component, List.of(), Set.of());
        }

        if (!literal.isEmpty()) {
            ops.add(new LiteralOp(literal.toString()));
        }

        return TemplateAst.of(source, null, List.copyOf(ops), null);
    }

    private static int emitScannedTag(@NonNull String source,
                                      int currentTokenEnd,
                                      int marker,
                                      int closeAngle,
                                      boolean allowClosing,
                                      boolean hasBackslash,
                                      int hoverDepth,
                                      int maxHoverCompileDepth,
                                      int[] nextSiteIndex,
                                      @NonNull Function<String, @Nullable TextColor> colorLookup,
                                      @NonNull StringBuilder literal,
                                      @NonNull List<TemplateOp> ops) {
        if (currentTokenEnd != marker) {
            TagArgumentParser.appendUnescapedText(source, currentTokenEnd, marker, hasBackslash, literal);
        }

        int newTokenEnd = closeAngle + 1;
        boolean closing = allowClosing && marker + 1 < closeAngle && source.charAt(marker + 1) == '/';
        boolean selfClosing = !closing && marker + 2 <= closeAngle && source.charAt(closeAngle - 1) == '/';
        int bodyStart = closing ? marker + 2 : marker + 1;
        int bodyEnd = selfClosing ? closeAngle - 1 : closeAngle;

        TemplateOp op = parseTagOp(
                source, marker, newTokenEnd, bodyStart, bodyEnd, closing, selfClosing,
                hoverDepth, maxHoverCompileDepth, nextSiteIndex, colorLookup);
        if (op == null) {
            TagArgumentParser.appendUnescapedText(source, marker, newTokenEnd, hasBackslash, literal);
        } else {
            if (!literal.isEmpty()) {
                ops.add(new LiteralOp(literal.toString()));
                literal.setLength(0);
            }
            ops.add(op);
        }
        return newTokenEnd;
    }

    private static @Nullable TemplateOp parseTagOp(@NonNull String source,
                                                   int tokenStart,
                                                   int tokenEnd,
                                                   int bodyStart,
                                                   int bodyEnd,
                                                   boolean closing,
                                                   boolean selfClosing,
                                                   int hoverDepth,
                                                   int maxHoverCompileDepth,
                                                   int[] nextSiteIndex,
                                                   @NonNull Function<String, @Nullable TextColor> colorLookup) {
        if (bodyStart >= bodyEnd) return null;

        String raw = source.substring(tokenStart, tokenEnd);
        TagArgumentParser.SplitResult split = TagArgumentParser.splitParts(source, bodyStart, bodyEnd);
        List<String> parts = split.parts();
        if (parts.isEmpty()) return null;

        String name = parts.getFirst().toLowerCase(Locale.ROOT);
        if (!closing && !TagArgumentParser.isValidTagName(name)) {
            return null;
        }

        List<String> arguments = parts.size() == 1 ? List.of() : List.copyOf(parts.subList(1, parts.size()));
        StandardTag standardTag = StandardTagIndex.tagForName(name);

        if (closing) {
            return new CloseTagOp(raw, name, arguments, standardTag);
        }

        int siteIndex = nextSiteIndex[0]++;
        boolean hasDynamicArgs = false;
        for (String arg : arguments) {
            if (arg.indexOf('<') >= 0) {
                hasDynamicArgs = true;
                break;
            }
        }

        int unquotedDynamicArgMask = split.unquotedDynamicArgMask();
        CompiledTag compiled = standardTag != null
                ? StandardTagCompiler.compile(
                standardTag, name, arguments, hasDynamicArgs, unquotedDynamicArgMask,
                hoverDepth, maxHoverCompileDepth, colorLookup,
                (nestedSrc, nextDepth) -> lex(nestedSrc, nextDepth, maxHoverCompileDepth, nextSiteIndex, colorLookup))
                : null;

        return new OpenTagOp(raw, name, arguments, selfClosing, hasDynamicArgs, unquotedDynamicArgMask, standardTag, compiled, siteIndex);
    }

}
