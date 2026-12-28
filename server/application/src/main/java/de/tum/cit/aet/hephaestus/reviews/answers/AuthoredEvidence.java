package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class AuthoredEvidence {
    private AuthoredEvidence() {}

    static boolean contains(
            ObjectMapper mapper,
            String body,
            String path,
            String entries,
            String owner,
            String author,
            List<EvidenceCitation> citations) {
        var named = citations.stream()
                .filter(citation -> citation.sourcePath().equals(path))
                .toList();
        if (named.isEmpty()) return false;
        Pattern records = Pattern.compile(entries);
        try (var parser = mapper.createParser(body)) {
            while (parser.nextToken() != null) {
                if (parser.currentToken() != JsonToken.START_OBJECT) continue;
                String pointer = parser.streamReadContext().pathAsPointer().toString();
                if (!records.matcher(pointer).matches()) continue;
                int first = Math.toIntExact(parser.currentTokenLocation().getCharOffset());
                var record = mapper.readTree(parser);
                int last = Math.toIntExact(parser.currentLocation().getCharOffset());
                if (!author.equals(record.path(owner).asString(""))) continue;
                if (named.stream().anyMatch(citation -> {
                    var quote = citation.quote();
                    boolean own = ownWords(mapper, record, quote);
                    return (own
                                    && ((citation.path().equals(path)
                                                    && within(body, quote, first, last, citation.startLine()))
                                            || citation.path().equals(path + "#" + pointer + "/text")
                                            || citation.path().equals(path + "#" + pointer + "/body")))
                            || (citation.path().equals(path + "#" + pointer + "/state")
                                    && record.path("state").asString("").equals(quote));
                })) return true;
            }
        }
        return false;
    }

    private static boolean ownWords(ObjectMapper mapper, JsonNode record, String quote) {
        if (record.path("forwarded").asBoolean(false) || record.hasNonNull("forwardedMessage")) return false;
        String text = record.path("text").asString(record.path("body").asString(""));
        String direct = text.lines()
                .filter(line -> !line.stripLeading().startsWith(">"))
                .collect(Collectors.joining("\n"));
        if (direct.contains(quote)) return true;
        String literal = mapper.valueToTree(direct).toString();
        return literal.substring(1, literal.length() - 1).contains(quote);
    }

    private static boolean within(String record, String quote, int first, int last, int line) {
        int lineStart = 0;
        for (int current = 1; current < line; current++) {
            int next = record.indexOf('\n', lineStart);
            if (next < 0 || next >= last) return false;
            lineStart = next + 1;
        }
        int lineEnd = record.indexOf('\n', lineStart);
        int start = record.indexOf(quote, Math.max(first, lineStart));
        return start >= 0 && (lineEnd < 0 || start < lineEnd) && start + quote.length() <= last;
    }
}
