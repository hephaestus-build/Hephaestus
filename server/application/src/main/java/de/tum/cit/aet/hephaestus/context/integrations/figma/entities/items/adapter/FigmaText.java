package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * How the FigJam index reads text, in one place, so it reads text exactly as the plugin's preview shows it
 * ({@code figma-plugin/src/capture.ts} normalizes it, {@code figma-plugin/src/preview.ts} words it). Every method runs
 * in time linear in the text, and no result can hold a line break or half of a surrogate pair.
 */
final class FigmaText {
    /** What an empty name, note or cell reads as, here and in the preview. */
    static final String EMPTY = "(empty)";

    private static final char REPLACEMENT = '�';

    private FigmaText() {}

    /**
     * The lines of a text. Every line break that Java's {@code \R} matches ({@code \n}, {@code \r\n}, {@code \r},
     * {@code \v}, {@code \f}, NEL, U+2028, U+2029) ends a line, as the plugin turns each into {@code \n}. Empty text
     * has no lines; text of only line breaks has one empty line for each break.
     */
    static List<String> lines(String text) {
        if (text.isEmpty()) return List.of();
        var lines = new ArrayList<String>();
        var line = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isLineBreak(c)) {
                lines.add(line.toString());
                line.setLength(0);
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
            } else if (Character.isHighSurrogate(c)
                    && i + 1 < text.length()
                    && Character.isLowSurrogate(text.charAt(i + 1))) {
                line.append(c).append(text.charAt(++i));
            } else {
                // A lone half of a surrogate pair is no character: it reads as U+FFFD, as the plugin writes it.
                line.append(Character.isSurrogate(c) ? REPLACEMENT : c);
            }
        }
        // A final break ends the last line and starts none, as in String.lines().
        if (!line.isEmpty() || !isLineBreak(text.charAt(text.length() - 1))) lines.add(line.toString());
        return List.copyOf(lines);
    }

    /** One citable line for each line of the text, each with its name; empty text is one line that says so. */
    static List<String> prefixed(String name, String text) {
        var lines = lines(text);
        if (lines.isEmpty()) return List.of(name + ": " + EMPTY);
        return lines.stream().map(line -> name + ": " + line).toList();
    }

    static String shown(String text) {
        return text.isEmpty() ? EMPTY : text;
    }

    static String plural(int count, String noun) {
        // Grouped, as the preview writes it: "1,000 rows".
        return String.format(Locale.ROOT, "%,d", count) + " " + noun + (count == 1 ? "" : "s");
    }

    /** The first line, or nothing. */
    static String firstLine(String text) {
        // Read only up to the first break: a long text costs no more than its first line.
        int end = 0;
        while (end < text.length() && !isLineBreak(text.charAt(end))) end++;
        List<String> lines = lines(text.substring(0, end));
        return lines.isEmpty() ? "" : lines.getFirst();
    }

    /** What JavaScript's {@code trim()} leaves: the preview names a header blank by the same rule. */
    static String jsTrim(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isJsSpace(text.charAt(start))) start++;
        while (end > start && isJsSpace(text.charAt(end - 1))) end--;
        return text.substring(start, end);
    }

    /** The first {@code limit} code points, so a character outside the Basic Multilingual Plane is never cut. */
    static String cut(String text, int limit) {
        if (text.codePointCount(0, text.length()) <= limit) return text;
        return text.substring(0, text.offsetByCodePoints(0, limit - 1)) + "…";
    }

    private static boolean isLineBreak(char c) {
        return c == '\n' || c == '\u000B' || c == '\f' || c == '\r' || c == '\u0085' || c == ' ' || c == ' ';
    }

    /** JavaScript's WhiteSpace and LineTerminator (ECMA-262 § 12.2, § 12.3). */
    private static boolean isJsSpace(char c) {
        return c == '\t'
                || c == '\n'
                || c == '\u000B'
                || c == '\f'
                || c == '\r'
                || c == ' '
                || c == ' '
                || c == ' '
                || (c >= ' ' && c <= ' ')
                || c == ' '
                || c == ' '
                || c == ' '
                || c == ' '
                || c == '　'
                || c == '﻿';
    }
}
