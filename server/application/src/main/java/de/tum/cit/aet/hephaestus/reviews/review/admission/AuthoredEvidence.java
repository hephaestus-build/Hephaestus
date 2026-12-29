package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class AuthoredEvidence {
    private AuthoredEvidence() {}

    public static @Nullable JsonNode writer(
            ObjectMapper mapper, String body, String path, String entries, EvidenceCitation citation, int offset) {
        if (!citation.sourcePath().equals(path)) return null;
        Pattern records = Pattern.compile(entries);
        if (!citation.path().equals(path)) {
            String prefix = path + "#/";
            if (!citation.path().startsWith(prefix)) return null;
            String pointer = citation.path()
                    .substring(prefix.length() - 1, citation.path().lastIndexOf('/'));
            return records.matcher(pointer).matches() ? mapper.readTree(body).at(pointer) : null;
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
                // A record ends inside a larger document. Reading a tree from this parser would reject the
                // following messages as trailing tokens.
                parser.skipChildren();
                long end = parser.currentLocation().getCharOffset();
                if (offset < end) return mapper.readTree(body.substring(Math.toIntExact(first), Math.toIntExact(end)));
            }
        }
        return null;
    }

    public static @Nullable String field(@Nullable JsonNode record, String... names) {
        if (record != null)
            for (String name : names) {
                var value = record.path(name).asString("");
                if (!value.isBlank()) return value;
            }
        return null;
    }
}
