package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What an earlier release stored when the composer edited its own posted comments: new feedback that replaces the posted
 * one, a planned copy for each of its comments, and the send that writes them. Nothing stores an edit any more, but the
 * rows and a send that still waits stay.
 */
final class EarlierEdits {

    private EarlierEdits() {}

    /**
     * Stores an edit of the posted {@code target} by {@code reviewId}, with its send queued. The summary rests on
     * {@code summary} and each note on {@code note}. The review keeps the public history that the edit was composed on.
     */
    static UUID store(
            ApplicationContext context, UUID target, UUID reviewId, String words, Result summary, Result note) {
        var feedback = context.getBean(FeedbackRepository.class);
        var copies = context.getBean(FeedbackCopyRepository.class);
        var mapper = context.getBean(JsonMapper.class);
        var now = context.getBean(Clock.class).instant();
        return Objects.requireNonNull(new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                .execute(_ -> {
                    var edited = feedback.findById(target).orElseThrow();
                    long workspaceId = edited.getWorkspaceId();
                    // The first package of a review has the review's own id, and each later one another id.
                    UUID rootId = FeedbackIds.onWork(workspaceId, reviewId, edited.getDeveloperId());
                    var root = feedback.findByIdAndWorkspaceId(rootId, workspaceId);
                    UUID id = root.isEmpty() ? rootId : UUID.randomUUID();
                    int edits =
                            root.map(row -> row.getComposition().path("edits").asInt(0))
                                            .orElse(0)
                                    + 1;
                    var composition = mapper.createObjectNode()
                            .put("root", rootId.toString())
                            .put("editOf", target.toString())
                            .put("draftId", id.toString().replace("-", "").repeat(2))
                            .put("edits", edits)
                            .put("latest", id.toString());
                    var row = Feedback.builder()
                            .id(id)
                            .workspaceId(workspaceId)
                            .reviewId(reviewId)
                            .itemId(edited.getItemId())
                            .itemKind(edited.getItemKind())
                            .itemTool(edited.getItemTool())
                            .developerId(edited.getDeveloperId())
                            .destination(FeedbackDestination.ON_WORK)
                            .state(FeedbackState.READY)
                            .body(words)
                            .composition(composition)
                            .replacesId(target)
                            .createdAt(now)
                            .build();
                    var results = Stream.of(note, summary)
                            .map(Result::getId)
                            .distinct()
                            .toList();
                    var sources = IntStream.range(0, results.size())
                            .mapToObj(ordinal -> TextSource.builder()
                                    .id(FeedbackIds.basis(id, results.get(ordinal), null))
                                    .workspaceId(workspaceId)
                                    .feedbackId(id)
                                    .resultId(results.get(ordinal))
                                    .developerId(edited.getDeveloperId())
                                    .ordinal(ordinal)
                                    .build())
                            .toList();
                    var planned = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, target).stream()
                            .map(copy -> {
                                UUID copyId = FeedbackIds.copy(id, copy.getKind(), copy.getPosition());
                                return FeedbackCopy.builder()
                                        .id(copyId)
                                        .workspaceId(workspaceId)
                                        .feedbackId(id)
                                        .kind(copy.getKind())
                                        .position(copy.getPosition())
                                        .body(copy.getBody() == null ? null : "Check the exception type.")
                                        .path(copy.getPath())
                                        .startLine(copy.getStartLine())
                                        .endLine(copy.getEndLine())
                                        .side(copy.getSide())
                                        .state(FeedbackCopyState.PLANNED)
                                        .writeKey(copyId.toString())
                                        .createdAt(now)
                                        .build();
                            })
                            .toList();
                    var trace = new FeedbackCompositionTrace(
                            planned.stream()
                                    .map(copy -> new FeedbackCompositionTrace.CopySupport(
                                            copy.getKind(),
                                            copy.getPosition(),
                                            List.of(new FeedbackCompositionTrace.Support(
                                                    (copy.getKind() == FeedbackCopyKind.SUMMARY ? summary : note)
                                                            .getId(),
                                                    null))))
                                    .toList(),
                            List.of(),
                            null,
                            null,
                            context.getBean(FeedbackPublicationContext.class)
                                    .issue(
                                            workspaceId,
                                            Objects.requireNonNull(edited.getItemId()),
                                            reviewId,
                                            List.of(edited.getDeveloperId())));
                    context.getBean(JdbcTemplate.class)
                            .update(
                                    "UPDATE review SET checks = jsonb_set(checks, '{feedbackComposition}',"
                                            + " COALESCE(checks -> 'feedbackComposition', '{}'::jsonb)"
                                            + " || jsonb_build_object(CAST(? AS text), CAST(? AS jsonb)))"
                                            + " WHERE workspace_id = ? AND id = ?",
                                    id.toString(),
                                    mapper.writeValueAsString(trace),
                                    workspaceId,
                                    reviewId);
                    context.getBean(FeedbackLedgerRecorder.class)
                            .record(
                                    row,
                                    sources,
                                    planned,
                                    null,
                                    new FeedbackCopiedIdentities.CopiedPeople(false, List.of()),
                                    now);
                    root.ifPresent(first -> {
                        var state = (ObjectNode) first.getComposition().deepCopy();
                        state.put("edits", edits).put("latest", id.toString());
                        feedback.updateComposition(workspaceId, rootId, state);
                    });
                    context.getBean(FeedbackSendQueue.class)
                            .queue(row, FeedbackSendAction.POST, FeedbackSendState.PENDING);
                    return id;
                }));
    }
}
