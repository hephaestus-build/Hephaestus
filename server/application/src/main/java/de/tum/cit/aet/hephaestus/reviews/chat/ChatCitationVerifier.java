package de.tum.cit.aet.hephaestus.reviews.chat;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.admission.AuthoredEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerdict;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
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
    public CitationVerdict verify(CitationCheck check) {
        return new CitationVerdict(List.of(), Map.of());
    }

    @Override
    public Authorship authorship(
            ItemKind item, EvidenceCitation first, long person, Function<String, @Nullable String> record) {
        if (!item.equals(THREAD)) return Authorship.NOT_APPLICABLE;
        String body = record.apply(RECORD);
        if (body == null) return Authorship.BY_OTHER;
        String account = Long.toString(person);
        String login = json.readTree(body)
                .path("messages")
                .valueStream()
                .filter(message -> account.equals(message.path("accountId").asString("")))
                .map(message -> message.path("authorLogin").asString(""))
                .filter(value -> !value.isBlank())
                .findFirst()
                .orElse(null);
        return AuthoredEvidence.contains(
                        json, body, RECORD, "/messages/\\d+", "accountId", account, "authorLogin", login, first)
                ? Authorship.BY_PERSON
                : Authorship.BY_OTHER;
    }

    @Override
    public @Nullable String writerLabel(
            EvidenceCitation citation, int offset, Function<String, @Nullable String> record) {
        String body = record.apply(RECORD);
        return body == null
                ? null
                : AuthoredEvidence.writerLabel(json, body, RECORD, "/messages/\\d+", citation, offset);
    }

    @Override
    public String authorCorrection() {
        return "Put a turn by the participant under review first.";
    }
}
