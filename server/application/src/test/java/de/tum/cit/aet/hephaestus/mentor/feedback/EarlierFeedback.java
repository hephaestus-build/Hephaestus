package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.actions.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * What an earlier release stored when a review wrote its own feedback: the feedback with its sources and copies, and
 * the queued send of a comment that the gate allowed.
 */
public final class EarlierFeedback {

    private EarlierFeedback() {}

    public static void write(ApplicationContext context, long workspaceId, UUID reviewId, List<FeedbackDraft> drafts) {
        var rows = context.getBean(FeedbackRepository.class);
        var ledger = context.getBean(FeedbackLedgerRecorder.class);
        new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).executeWithoutResult(_ -> {
            var reviews = context.getBean(ReviewRepository.class);
            var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
            var origin = ledger.origin(workspaceId, review.getItemId(), drafts);
            var copied = ledger.copiedPeople(drafts);
            var at = context.getBean(Clock.class).instant().truncatedTo(ChronoUnit.MICROS);
            for (int i = 0; i < drafts.size(); i++) {
                var draft = drafts.get(i);
                if (rows.findByIdAndWorkspaceId(draft.id(), workspaceId).isPresent()) continue;
                recordComposition(reviews, review, draft);
                var row = row(draft, origin, at);
                ledger.record(row, sources(draft), copies(draft, at), draft.model(), copied.get(i), at);
                var sealedAt = review.getSealedAt();
                decide(context, row, OnWorkCopyDeadline.of(sealedAt != null && sealedAt.isBefore(at) ? sealedAt : at));
            }
            ledger.recordForReview(workspaceId, reviewId, drafts);
        });
    }

    private static void recordComposition(ReviewRepository reviews, Review review, FeedbackDraft draft) {
        if (draft.composition() == null) return;
        var checks = (ObjectNode) review.getChecks().deepCopy();
        checks.withObject("feedbackComposition")
                .set(draft.id().toString(), new JsonMapper().valueToTree(draft.composition()));
        review.setChecks(checks);
        reviews.saveAndFlush(review);
    }

    private static Feedback row(FeedbackDraft draft, ItemOrigins.@Nullable Origin origin, Instant at) {
        var source = draft.itemId() == null ? null : origin;
        return Feedback.builder()
                .id(draft.id())
                .workspaceId(draft.workspaceId())
                .reviewId(draft.reviewId())
                .itemId(draft.itemId())
                .itemKind(source == null ? null : source.kind())
                .itemTool(source == null ? null : source.tool())
                .developerId(draft.developerId())
                .destination(draft.destination())
                .state(draft.state())
                .stopReason(draft.stopReason())
                .body(draft.body())
                .checks(Map.copyOf(draft.checks()))
                .composition(JsonNodeFactory.instance.objectNode())
                .createdAt(at)
                .build();
    }

    private static List<TextSource> sources(FeedbackDraft draft) {
        return draft.basis().stream()
                .map(input -> TextSource.builder()
                        .id(FeedbackIds.basis(draft.id(), input.resultId(), input.problemId()))
                        .workspaceId(draft.workspaceId())
                        .feedbackId(draft.id())
                        .resultId(input.resultId())
                        .problemId(input.problemId())
                        .developerId(draft.developerId())
                        .ordinal(input.ordinal())
                        .build())
                .toList();
    }

    private static List<FeedbackCopy> copies(FeedbackDraft draft, Instant at) {
        var reason = draft.state() == FeedbackState.WITHHELD ? draft.stopReason() : null;
        return draft.copies().stream()
                .map(input -> FeedbackCopy.builder()
                        .id(input.id())
                        .workspaceId(draft.workspaceId())
                        .feedbackId(draft.id())
                        .kind(input.kind())
                        .position(input.position())
                        .body(input.body())
                        .path(input.path())
                        .startLine(input.startLine())
                        .endLine(input.endLine())
                        .side(
                                input.side() == null
                                        ? null
                                        : CitationSide.valueOf(input.side().name()))
                        .state(reason == null ? FeedbackCopyState.PLANNED : FeedbackCopyState.WITHHELD)
                        .stopReason(reason)
                        .writeKey(input.writeKey())
                        .createdAt(at)
                        .build())
                .toList();
    }

    /** Decides stored feedback as the review that wrote it did: its send is queued, or the feedback is withheld. */
    static void prepared(ApplicationContext context, Feedback row, Instant deadline) {
        new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                .executeWithoutResult(_ -> decide(context, row, deadline));
    }

    private static void decide(ApplicationContext context, Feedback row, Instant deadline) {
        if (row.getState() != FeedbackState.READY) return;
        var policy = context.getBean(FeedbackDeliveryPolicy.class);
        var sends = context.getBean(FeedbackSendQueue.class);
        var check = policy.check(row, FeedbackCheckStage.COMPOSITION);
        if (!check.allowed()) {
            policy.withhold(row, Objects.requireNonNull(check.reason()));
            return;
        }
        if (row.getDestination() != FeedbackDestination.ON_WORK) return;
        var automatic = policy.check(row, FeedbackCheckStage.AUTOMATIC);
        if (!automatic.allowed()) {
            policy.withhold(row, Objects.requireNonNull(automatic.reason()));
            return;
        }
        if (sends.workTarget(row).isEmpty()) {
            policy.withhold(row, FeedbackStopReason.ITEM_NOT_VISIBLE);
            return;
        }
        sends.queue(row, FeedbackSendAction.POST, FeedbackSendState.PENDING);
        expiresAt(context.getBean(JdbcTemplate.class), row, deadline);
    }

    /** The send that a review queued had a deadline for its first write. */
    static void expiresAt(JdbcTemplate jdbc, Feedback row, Instant deadline) {
        jdbc.update(
                "UPDATE agent_action SET expires_at = ? WHERE workspace_id = ? AND state = 'ADMITTED'"
                        + " AND starts_with(idempotency_key, ?)",
                Timestamp.from(deadline),
                row.getWorkspaceId(),
                FeedbackSendQueue.ownerPrefix(row.getId()));
    }
}
