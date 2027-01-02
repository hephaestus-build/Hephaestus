package de.tum.cit.aet.hephaestus.context.evidence.pin;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/** Only verified authors supply sentences. Names find mentions in a copy, never the identity of its author. */
final class ErasedText implements UnaryOperator<String> {
    private static final Pattern WORD = Pattern.compile("\\[erased\\]|[\\p{L}\\p{M}\\p{N}_]++|[^\\s\\p{Z}]");
    private static final String ERASED = "[erased]";
    private final Map<String, List<List<String>>> phrases = new HashMap<>();

    private boolean participated;

    boolean participated() {
        return participated;
    }

    ErasedText(List<String> names) {
        for (String value : names) {
            var name = value.strip();
            if (name.isEmpty() || name.codePoints().anyMatch(Character::isWhitespace) || name.equals("@")) continue;
            add(tokens(name.contains("@") ? name : "@" + name));
        }
    }

    void collect(String original) {
        participated = true;
        var sentences = BreakIterator.getSentenceInstance(Locale.ROOT);
        sentences.setText(original);
        int start = sentences.first();
        for (int end = sentences.next(); end != BreakIterator.DONE; start = end, end = sentences.next()) {
            var sentence = tokens(original.substring(start, end));
            while (!sentence.isEmpty() && ".!?".contains(sentence.getLast().word())) sentence.removeLast();
            // Short acknowledgments and common fragments cannot identify a quotation.
            if (sentence.stream()
                            .filter(token ->
                                    Character.isLetterOrDigit(token.word().codePointAt(0)))
                            .count()
                    >= 4) add(sentence);
        }
    }

    private void add(List<Token> tokens) {
        if (tokens.isEmpty()) return;
        var phrase = tokens.stream().map(Token::word).toList();
        phrases.computeIfAbsent(phrase.getFirst(), _ -> new ArrayList<>()).add(phrase);
    }

    private record Token(int start, int end, String word) {}

    private static List<Token> tokens(String text) {
        var result = new ArrayList<Token>();
        var matcher = WORD.matcher(text);
        while (matcher.find()) {
            var word = matcher.group();
            if (word.equals(">") && (matcher.start() == 0 || text.charAt(matcher.start() - 1) == '\n')) continue;
            result.add(new Token(matcher.start(), matcher.end(), word));
        }
        return result;
    }

    private static boolean addressBoundary(String text, int start, int end) {
        if (start > 0
                && (Character.isLetterOrDigit(text.codePointBefore(start))
                        || "._-+@".indexOf(text.charAt(start - 1)) >= 0)) return false;
        if (end == text.length()) return true;
        char next = text.charAt(end);
        return "_-+@".indexOf(next) < 0
                && !(next == '.' && end + 1 < text.length() && Character.isLetterOrDigit(text.codePointAt(end + 1)));
    }

    @Override
    public String apply(String text) {
        if (phrases.isEmpty()) return text;
        var tokens = tokens(text);
        var result = new StringBuilder();
        int copied = 0;
        int through = -1;
        for (int i = 0; i < tokens.size(); i++) {
            var token = tokens.get(i);
            for (var phrase : phrases.getOrDefault(token.word(), List.of())) {
                if (i + phrase.size() > tokens.size()) continue;
                int j = 1;
                while (j < phrase.size()
                        && phrase.get(j).equals(tokens.get(i + j).word())) j++;
                if (j != phrase.size()) continue;
                if (phrase.contains("@")
                        && !addressBoundary(
                                text, token.start(), tokens.get(i + j - 1).end())) continue;
                if (through < i) result.append(text, copied, token.start()).append(ERASED);
                through = Math.max(through, i + j - 1);
                copied = tokens.get(through).end();
            }
        }
        return copied == 0 ? text : result.append(text, copied, text.length()).toString();
    }
}
