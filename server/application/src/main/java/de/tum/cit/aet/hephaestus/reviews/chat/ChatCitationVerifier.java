package de.tum.cit.aet.hephaestus.reviews.chat;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.admission.AuthoredEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ChatCitationVerifier implements CitationVerifier {
    private static final ItemKind THREAD = new ItemKind("chat.thread");
    private static final String RECORD = "context/conversation_thread.json";
    private final ObjectMapper json;

    @Override
    public Set<ItemKind> kinds() {
        return Set.of(THREAD);
    }

    @Override
    public @Nullable String writer(EvidenceCitation citation, int offset, Function<String, @Nullable String> record) {
        return AuthoredEvidence.field(author(citation, offset, record), "accountId");
    }

    @Override
    public @Nullable String writerLabel(
            EvidenceCitation citation, int offset, Function<String, @Nullable String> record) {
        return AuthoredEvidence.field(author(citation, offset, record), "authorName", "authorLogin", "author");
    }

    private @Nullable JsonNode author(
            EvidenceCitation citation, int offset, Function<String, @Nullable String> record) {
        String body = record.apply(RECORD);
        return body == null ? null : AuthoredEvidence.writer(json, body, RECORD, "/messages/\\d+", citation, offset);
    }
}
