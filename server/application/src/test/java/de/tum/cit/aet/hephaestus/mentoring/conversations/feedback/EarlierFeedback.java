package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScope;
import de.tum.cit.aet.hephaestus.context.commands.action.Wanted;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendAdapter;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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

    /** How long after its review the first write of a comment could start. */
    private static final Duration FIRST_WRITE = Duration.ofHours(2);

    private EarlierFeedback() {}

    public static void write(ApplicationContext context, long workspaceId, UUID reviewId, List<FeedbackDraft> drafts) {
        var rows = context.getBean(FeedbackRepository.class);
        new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).executeWithoutResult(_ -> {
            var reviews = context.getBean(ReviewRepository.class);
            var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
            // A practice page has no item.
            var origin = drafts.stream().allMatch(draft -> draft.destination() == FeedbackDestination.PRACTICE_PAGE)
                    ? null
                    : context.getBean(ItemOrigins.class).origin(workspaceId, review.getItemId());
            var at = context.getBean(Clock.class).instant().truncatedTo(ChronoUnit.MICROS);
            for (var draft : drafts) {
                if (rows.findByIdAndWorkspaceId(draft.id(), workspaceId).isPresent()) continue;
                recordComposition(reviews, review, draft);
                var row = row(draft, origin, at);
                store(context, row, sources(draft), copies(draft, at));
                var sealedAt = review.getSealedAt();
                decide(context, row, (sealedAt != null && sealedAt.isBefore(at) ? sealedAt : at).plus(FIRST_WRITE));
            }
            recordForReview(context, workspaceId, reviewId, drafts);
        });
    }

    /** Stores the rows of one feedback. Its copy record is not complete and names nobody. */
    static void store(ApplicationContext context, Feedback row, List<TextSource> sources, List<FeedbackCopy> planned) {
        context.getBean(FeedbackRepository.class).saveAndFlush(row);
        context.getBean(FeedbackBasisRepository.class).saveAllAndFlush(sources);
        context.getBean(FeedbackCopyRepository.class).saveAll(planned);
    }

    /** What the review keeps about each audience. Withheld feedback on the work counts only for its person. */
    private static void recordForReview(
            ApplicationContext context, long workspaceId, UUID reviewId, List<FeedbackDraft> drafts) {
        var rows = context.getBean(FeedbackRepository.class);
        var records = context.getBean(ReviewFeedbackRepository.class);
        String said = ReviewFeedbackState.FEEDBACK.name();
        drafts.stream()
                .filter(draft -> draft.destination() != FeedbackDestination.ON_WORK)
                .map(FeedbackDraft::developerId)
                .distinct()
                .sorted()
                .forEach(person -> records.write(
                        workspaceId, reviewId, ReviewFeedbackAudience.PERSON.name(), person, said, null, true));
        if (drafts.stream()
                .filter(draft -> draft.destination() == FeedbackDestination.ON_WORK)
                .anyMatch(draft -> rows.findByIdAndWorkspaceId(draft.id(), workspaceId)
                        .filter(row -> row.getState() != FeedbackState.WITHHELD)
                        .isPresent()))
            records.write(workspaceId, reviewId, ReviewFeedbackAudience.WORK.name(), null, said, null, true);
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
                        .id(FeedbackIds.basis(draft.id(), input.checkId(), input.problemId()))
                        .workspaceId(draft.workspaceId())
                        .feedbackId(draft.id())
                        .checkId(input.checkId())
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

    private static FeedbackCheck check(FeedbackDeliveryPolicy policy, Feedback row, FeedbackCheckStage stage) {
        return Objects.requireNonNull(
                policy.checkAll(row.getWorkspaceId(), List.of(row), stage).get(row.getId()));
    }

    private static void decide(ApplicationContext context, Feedback row, Instant deadline) {
        if (row.getState() != FeedbackState.READY) return;
        var policy = context.getBean(FeedbackDeliveryPolicy.class);
        var check = check(policy, row, FeedbackCheckStage.COMPOSITION);
        if (!check.allowed()) {
            policy.withhold(row, Objects.requireNonNull(check.reason()));
            return;
        }
        if (row.getDestination() != FeedbackDestination.ON_WORK) return;
        // A copy that rests on a marked result ended here, before the send gave the others their markers.
        context.getBean(FeedbackCopyRepository.class).withholdIncorrect(row.getWorkspaceId(), row.getId());
        var automatic = check(policy, row, FeedbackCheckStage.AUTOMATIC);
        if (!automatic.allowed()) {
            policy.withhold(row, Objects.requireNonNull(automatic.reason()));
            return;
        }
        var work = work(context, row);
        if (work.isEmpty()) {
            policy.withhold(row, FeedbackStopReason.ITEM_NOT_VISIBLE);
            return;
        }
        queuePost(context, row, work.get(), deadline);
    }

    /** Queues the send that writes the planned comments of the feedback, as the last release queued it. */
    static void queuePost(ApplicationContext context, Feedback row, @Nullable Instant deadline) {
        new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                .executeWithoutResult(
                        _ -> queuePost(context, row, work(context, row).orElseThrow(), deadline));
    }

    private static void queuePost(
            ApplicationContext context, Feedback row, Evidence.Work work, @Nullable Instant deadline) {
        long workspaceId = row.getWorkspaceId();
        var actions = context.getBean(AgentActions.class);
        var copies = context.getBean(FeedbackCopyRepository.class);
        String owner = FeedbackSendQueue.ownerPrefix(row.getId());
        var children = copies.lockByFeedbackId(workspaceId, row.getId());
        actions.withdrawWithKeyPrefix(workspaceId, owner);
        var delivery = new WorkCopyDelivery(workspaceId, work.target(), row.getDeveloperId());
        int generation = nextGeneration(context, delivery);
        var problems = context.getBean(FeedbackBasisRepository.class).findProblemIds(workspaceId, row.getId());
        String key = delivery.key(FeedbackSendAction.POST, problems, generation);
        for (var copy : children)
            if (copy.getState() == FeedbackCopyState.PLANNED)
                copies.mark(
                        copy, DeliveryKeys.workMarker(delivery.lane(), generation, key, WorkCopyDelivery.part(copy)));
        actions.enqueue(new ActionRequest(
                FeedbackSendAdapter.KIND,
                workspaceId,
                FeedbackSendQueue.workLane(workspaceId, work.target()),
                owner + delivery.lane() + ":w" + generation + ":POST",
                key,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("feedbackId", row.getId().toString())
                        .put("copyLane", delivery.lane())
                        .put("copyGeneration", generation),
                row.getDeveloperId(),
                FeedbackSendQueue.MAX_ATTEMPTS,
                deadline,
                null,
                new RestoreScope.Target(work.target(), Objects.requireNonNullElse(work.createdAt(), Instant.EPOCH)),
                Wanted.PRESENT,
                FeedbackSendAction.POST));
    }

    private static Optional<Evidence.Work> work(ApplicationContext context, Feedback row) {
        return context.getBean(Evidence.class).work(row.getWorkspaceId(), Objects.requireNonNull(row.getItemId()));
    }

    private static int nextGeneration(ApplicationContext context, WorkCopyDelivery delivery) {
        return Objects.requireNonNull(context.getBean(JdbcTemplate.class)
                .queryForObject("""
                INSERT INTO work_copy_generation AS g (workspace_id, account_id, copy_lane, last_generation)
                VALUES (?, ?, ?, 1)
                ON CONFLICT (workspace_id, copy_lane) DO UPDATE SET last_generation = g.last_generation + 1
                RETURNING last_generation
                """, Integer.class, delivery.workspaceId(), delivery.accountId(), delivery.lane()));
    }

    /**
     * Starts the writes of planned copies, as the last release did in the transaction that marked their send as
     * started. Until a receipt or a read answers, nobody knows whether a comment is on the work.
     */
    public static boolean startWrite(
            ApplicationContext context, long workspaceId, UUID feedbackId, List<UUID> copyIds) {
        var jdbc = context.getBean(JdbcTemplate.class);
        new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).executeWithoutResult(_ -> {
            for (UUID id : copyIds) {
                int started = jdbc.update("""
                        UPDATE comment_placement
                           SET seen = 'UNKNOWN', state = 'WRITE_STARTED', write_started_at = clock_timestamp(),
                               stop_reason = 'DELIVERY_UNCONFIRMED', last_error = NULL, readback = 'UNKNOWN'
                         WHERE workspace_id = ? AND owner_id = ? AND copy_id = ?
                           AND state = 'PLANNED' AND write_started_at IS NULL
                        """, workspaceId, feedbackId, id);
                if (started != 1) throw new IllegalStateException("The copy is not planned.");
            }
            jdbc.update("""
                    UPDATE comment_placement SET write_sent_at = clock_timestamp()
                     WHERE workspace_id = ? AND owner_id = ? AND state = 'WRITE_STARTED'
                       AND external_ref IS NULL AND posted_at IS NULL
                    """, workspaceId, feedbackId);
            jdbc.update(
                    "UPDATE feedback SET state = 'UNCONFIRMED', stop_reason = 'DELIVERY_UNCONFIRMED'"
                            + " WHERE workspace_id = ? AND id = ?",
                    workspaceId,
                    feedbackId);
        });
        return true;
    }
}
