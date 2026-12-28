package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class AuthoredEvidence {
    private AuthoredEvidence() {}

    public static boolean contains(
            ObjectMapper mapper,
            String body,
            String path,
            String entries,
            String owner,
            String author,
            String loginField,
            @Nullable String login,
            EvidenceCitation citation) {
        if (!citation.sourcePath().equals(path)) return false;
        Pattern records = Pattern.compile(entries);
        try (var parser = mapper.createParser(body)) {
            while (parser.nextToken() != null) {
                if (parser.currentToken() != JsonToken.START_OBJECT) continue;
                String pointer = parser.streamReadContext().pathAsPointer().toString();
                if (!records.matcher(pointer).matches()) continue;
                int first = Math.toIntExact(parser.currentTokenLocation().getCharOffset());
                var record = mapper.readTree(parser);
                int last = Math.toIntExact(parser.currentLocation().getCharOffset());
                String account = record.path(owner).asString("");
                if (account.isEmpty()
                        ? login == null || !login.equals(record.path(loginField).asString(""))
                        : !account.equals(author)) continue;
                String quote = citation.quote();
                boolean own = ownWords(mapper, record, quote);
                if ((own
                                && ((citation.path().equals(path)
                                                && within(body, quote, first, last, citation.startLine()))
                                        || citation.path().equals(path + "#" + pointer + "/text")
                                        || citation.path().equals(path + "#" + pointer + "/body")))
                        || (citation.path().equals(path + "#" + pointer + "/state")
                                && record.path("state").asString("").equals(quote))) return true;
            }
        }
        return false;
    }

    public static @Nullable String writerLabel(
            ObjectMapper mapper, String body, String path, String entries, EvidenceCitation citation, int offset) {
        if (!citation.sourcePath().equals(path)) return null;
        Pattern records = Pattern.compile(entries);
        if (!citation.path().equals(path)) {
            String prefix = path + "#/";
            if (!citation.path().startsWith(prefix)) return null;
            String pointer = citation.path()
                    .substring(prefix.length() - 1, citation.path().lastIndexOf('/'));
            return records.matcher(pointer).matches()
                    ? label(mapper.readTree(body).at(pointer))
                    : null;
        }
        try (var parser = mapper.createParser(body)) {
            while (parser.nextToken() != null) {
                if (parser.currentToken() != JsonToken.START_OBJECT
                        || !records.matcher(parser.streamReadContext()
                                        .pathAsPointer()
                                        .toString())
                                .matches()) continue;
                long first = parser.currentTokenLocation().getCharOffset();
                if (first > offset) return null;
                var record = mapper.readTree(parser);
                if (offset < parser.currentLocation().getCharOffset()) return label(record);
            }
        }
        return null;
    }

    private static @Nullable String label(JsonNode record) {
        for (String field : List.of("authorName", "authorLogin", "author")) {
            String value = record.path(field).asString("");
            if (!value.isBlank()) return value;
        }
        return null;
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
