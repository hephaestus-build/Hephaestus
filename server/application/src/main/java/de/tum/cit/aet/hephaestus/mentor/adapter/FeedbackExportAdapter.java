package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PendingAnswerRedactions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.export.MentorContent;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackExportRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Feedback delivered to the account, in the states its developer may learn of, with what was posted of it. Withdrawn
 * feedback leaves the app as text, so it leaves the export as text too: its dates stay.
 *
 * <p>Feedback that another person's active erasure froze keeps its dates and the account's responses, and leaves out its
 * text and pieces (#5622). The erasure found that the text derives from the erased person's data and deletes it, and the
 * practice page no longer shows it. The account's own responses stay its data until the erasure deletes them.
 *
 * <p>A posted conversation piece reads its words from its answer. When a remaining step of an active erasure will redact
 * that answer, the piece keeps its place and date and leaves out its words, as the conversation export leaves out the
 * answer (#5668).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackExportAdapter implements MentorContent {
    private final FeedbackExportRepository feedback;
    private final Removals removals;
    private final PendingAnswerRedactions pendingAnswers;

    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        return List.of(
                new Section(PortableField.FEEDBACK_RECEIVED, mapper.valueToTree(received(accountId))),
                new Section(PortableField.FEEDBACK_RESPONSES, mapper.valueToTree(responses(accountId))));
    }

    public List<Received> received(long accountId) {
        var received = feedback.findReceived(
                accountId,
                FeedbackState.VISIBLE_TO_DEVELOPER.stream().map(Enum::name).toList());
        var frozen = removals.heldInSnapshot(
                Removals.Held.FEEDBACK,
                received.stream()
                        .map(FeedbackExportRepository.Received::getFeedbackId)
                        .toList());
        var shown = received.stream()
                .filter(row -> row.getWithdrawnAt() == null && !frozen.contains(row.getFeedbackId()))
                .map(FeedbackExportRepository.Received::getFeedbackId)
                .toList();
        var posted = shown.isEmpty()
                ? List.<FeedbackExportRepository.Piece>of()
                : feedback.findPostedPieces(accountId, shown);
        var pendingPieces = pendingAnswers.pendingAmong(
                accountId,
                posted.stream()
                        .map(FeedbackExportRepository.Piece::getEntryId)
                        .filter(Objects::nonNull)
                        .toList());
        var pieces = posted.stream()
                .collect(Collectors.groupingBy(
                        FeedbackExportRepository.Piece::getFeedbackId,
                        Collectors.mapping(
                                p -> {
                                    UUID entry = p.getEntryId();
                                    boolean pending = entry != null && pendingPieces.contains(entry);
                                    return new Piece(
                                            p.getKind(),
                                            p.getPath(),
                                            p.getStartLine(),
                                            p.getEndLine(),
                                            pending ? null : p.getBody(),
                                            p.getPostedAt());
                                },
                                Collectors.toList())));
        return received.stream()
                .map(row -> {
                    boolean pending = frozen.contains(row.getFeedbackId());
                    boolean hidden = pending || row.getWithdrawnAt() != null;
                    return new Received(
                            row.getWorkspace(),
                            row.getFeedbackId(),
                            row.getDestination(),
                            hidden ? null : row.getBody(),
                            pieces.getOrDefault(row.getFeedbackId(), List.of()),
                            row.getCreatedAt(),
                            row.getDeliveredAt(),
                            row.getSeenAt(),
                            row.getWithdrawnAt(),
                            pending);
                })
                .toList();
    }

    public List<Response> responses(long accountId) {
        return feedback.findResponses(accountId).stream()
                .map(r -> new Response(
                        r.getWorkspace(),
                        r.getFeedbackId(),
                        r.getResolution(),
                        r.getUsefulness(),
                        r.getComment(),
                        r.getCreatedAt(),
                        r.getAnsweredAt(),
                        r.getRatedAt(),
                        r.getRatingNote()))
                .toList();
    }

    /**
     * One delivered feedback. A withdrawn feedback keeps its dates and drops its text.
     *
     * @param pieces what was posted on the work or in a conversation, in order
     * @param erasurePending another person's active erasure will delete this feedback: its dates stay, its text and
     *     pieces are left out (#5622)
     */
    public record Received(
            String workspace,
            UUID feedbackId,
            String destination,
            @Nullable String body,
            List<Piece> pieces,
            Instant createdAt,
            Instant deliveredAt,
            @Nullable Instant seenAt,
            @Nullable Instant withdrawnAt,
            boolean erasurePending) {}

    public record Piece(
            String kind,
            @Nullable String path,
            @Nullable Integer startLine,
            @Nullable Integer endLine,
            @Nullable String body,
            Instant postedAt) {}

    /** Every response the account gave, oldest first; the latest one per feedback is current. */
    public record Response(
            String workspace,
            UUID feedbackId,
            @Nullable String resolution,
            @Nullable String usefulness,
            @Nullable String comment,
            Instant createdAt,
            @Nullable Instant answeredAt,
            @Nullable Instant ratedAt,
            @Nullable String ratingNote) {}
}
