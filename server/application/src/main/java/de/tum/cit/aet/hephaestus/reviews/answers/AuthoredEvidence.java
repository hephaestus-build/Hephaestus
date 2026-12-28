package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.core.JsonToken;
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
                long first = parser.currentTokenLocation().getLineNr();
                var record = mapper.readTree(parser);
                long last = parser.currentTokenLocation().getLineNr();
                if (!author.equals(record.path(owner).asString(""))) continue;
                if (named.stream()
                        .anyMatch(citation -> (citation.path().equals(path)
                                        && first <= citation.startLine()
                                        && citation.endLine() <= last)
                                || citation.path().equals(path + "#" + pointer + "/text")
                                || citation.path().equals(path + "#" + pointer + "/body")
                                || citation.path().equals(path + "#" + pointer + "/state"))) return true;
            }
        }
        return false;
    }
}
