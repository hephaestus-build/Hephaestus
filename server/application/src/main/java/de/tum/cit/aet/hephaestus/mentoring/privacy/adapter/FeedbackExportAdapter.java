package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackExportRepository;
import de.tum.cit.aet.hephaestus.mentoring.privacy.export.ConversationContent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** The receipt belongs to the recipient. The text belongs to the conversation or the work where it appeared. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackExportAdapter implements ConversationContent {
    private final FeedbackExportRepository feedback;
    private final Removals removals;

    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        return List.of(
                new Section(PortableField.FEEDBACK_RECEIVED, mapper.valueToTree(received(accountId))),
                new Section(PortableField.FEEDBACK_RESPONSES, mapper.valueToTree(responses(accountId))));
    }

    public List<Received> received(long accountId) {
        var received = feedback.findReceived(accountId);
        var frozen = removals.heldInSnapshot(
                Removals.Held.CHECK,
                received.stream()
                        .map(FeedbackExportRepository.Received::getCheckId)
                        .distinct()
                        .toList());
        return received.stream()
                .map(row -> new Received(
                        row.getWorkspace(),
                        row.getFindingId(),
                        row.getPlace(),
                        row.getDeliveredAt(),
                        row.getWithdrawn(),
                        frozen.contains(row.getCheckId())))
                .toList();
    }

    public List<Response> responses(long accountId) {
        return feedback.findResponses(accountId).stream()
                .map(r -> new Response(
                        r.getWorkspace(),
                        r.getFindingId(),
                        r.getResolution(),
                        r.getUsefulness(),
                        r.getComment(),
                        r.getAdminsMayRead(),
                        r.getCreatedAt()))
                .toList();
    }

    public record Received(
            String workspace,
            UUID findingId,
            String place,
            Instant deliveredAt,
            boolean withdrawn,
            boolean erasurePending) {}

    public record Response(
            String workspace,
            UUID findingId,
            @Nullable String resolution,
            @Nullable String usefulness,
            @Nullable String comment,
            boolean adminsMayRead,
            Instant createdAt) {}
}
