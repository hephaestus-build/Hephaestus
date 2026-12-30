package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.TextSource;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@TestComponent
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeModelTestFixtures {
    private final PracticeVersionService versions;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @PersistenceContext
    private @Nullable EntityManager entities;

    public record Work(Practice practice, Item item, Review review, ReviewJob job) {}

    @Transactional
    public Work work(Workspace workspace, String slug, String kind, long sourceId) {
        return work(workspace, slug, kind, sourceId, ReviewAudience.PERSONAL);
    }

    /** As above, reviewed for {@code audience}. */
    @Transactional
    public Work work(Workspace workspace, String slug, String kind, long sourceId, ReviewAudience audience) {
        return work(workspace, slug, kind, sourceId, audience, null);
    }

    /** Persist the importing connection with the item when the source has one. */
    @Transactional
    public Work work(
            Workspace workspace,
            String slug,
            String kind,
            long sourceId,
            ReviewAudience audience,
            @Nullable Long connectionId) {
        var manager = Objects.requireNonNull(entities);
        var itemKind = new ItemKind(kind);
        var definition = DefinitionTestFixtures.withLineNotes(
                DefinitionTestFixtures.withReviewOn(
                        DefinitionTestFixtures.definition(itemKind, slug, "Check the retained fixture work.", null),
                        new ReviewOn(List.of(), Map.of())),
                false);
        var practice = versions.create(
                new PracticeVersionService.NewPractice(workspace.getId(), slug, itemKind, definition, null, 0, null));
        var item = new Item();
        item.setWorkspaceId(workspace.getId());
        item.setKind(itemKind);
        item.setSourceId(sourceId);
        item.setConnectionId(connectionId);
        if (connectionId != null) {
            item.setSourceTool(jdbc.queryForObject(
                    "SELECT kind FROM connection WHERE workspace_id = ? AND id = ?",
                    String.class,
                    workspace.getId(),
                    connectionId));
        }
        item.setCreatedAt(Instant.now());
        manager.persist(item);
        manager.flush();
        var now = Instant.now();
        var review = Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .itemId(Objects.requireNonNull(item.getId()))
                .itemKind(item.getKind().value())
                .itemVersion("fixture:1")
                .origin(ReviewOrigin.REQUEST)
                .versionKind(ReviewVersionKind.ITEM_REVISION)
                .audience(audience)
                .status(ReviewStatus.RUNNING)
                .orderedAt(now)
                .createdAt(now)
                .build();
        manager.persist(review);
        var models = List.of(new BoundModelSlot(
                "review", ModelKind.CHAT, new FrozenModel("fixture", "OPENAI", "fixture", null, Map.of())));
        String digest = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT review_model_digest(CAST(? AS jsonb))", String.class, mapper.writeValueAsString(models)));
        manager.persist(ReviewPractice.builder()
                .workspaceId(workspace.getId())
                .reviewId(review.getId())
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .level(PracticeLevel.ITEM)
                .status(ReviewPracticeStatus.READY)
                .method(new ReviewMethod(1, digest, models))
                .build());
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(review.getId());
        job.setInput(new ReviewJobInput(
                Objects.requireNonNull(item.getId()),
                List.of(new ReviewAssignmentId(
                        review.getId(), practice.getId(), Objects.requireNonNull(item.getId())))));
        job.setConfigSnapshot(mapper.valueToTree(Map.of("model", "fixture")));
        job.setTraceId(job.getId().toString().replace("-", ""));
        manager.persist(RuntimeJobTestData.persistRun(jdbc, job));
        manager.flush();
        return new Work(practice, item, review, job);
    }

    @Transactional(readOnly = true)
    public Work forJob(ReviewJob job) {
        var manager = Objects.requireNonNull(entities);
        var input = Objects.requireNonNull(job.getInput());
        var assignment = input.assignments().getFirst();
        return new Work(
                Objects.requireNonNull(manager.find(Practice.class, assignment.practiceId())),
                Objects.requireNonNull(manager.find(Item.class, assignment.itemId())),
                Objects.requireNonNull(manager.find(Review.class, assignment.reviewId())),
                job);
    }

    @Transactional
    public Work forkReview(Work work) {
        var manager = Objects.requireNonNull(entities);
        var now = Instant.now();
        var review = Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(work.review().getWorkspaceId())
                .itemId(work.review().getItemId())
                .itemKind(work.item().getKind().value())
                .itemVersion(work.review().getItemVersion())
                .origin(ReviewOrigin.REQUEST)
                .versionKind(ReviewVersionKind.ITEM_REVISION)
                .audience(ReviewAudience.PERSONAL)
                .status(ReviewStatus.RUNNING)
                .orderedAt(now)
                .createdAt(now)
                .build();
        manager.persist(review);
        var original = Objects.requireNonNull(manager.find(
                ReviewPractice.class,
                new ReviewPractice.Id(work.review().getId(), work.practice().getId())));
        manager.persist(ReviewPractice.builder()
                .workspaceId(review.getWorkspaceId())
                .reviewId(review.getId())
                .practiceId(work.practice().getId())
                .practiceVersionId(original.getPracticeVersionId())
                .level(original.getLevel())
                .status(ReviewPracticeStatus.READY)
                .method(original.getMethod())
                .build());
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(review.getWorkspaceId());
        job.setReviewId(review.getId());
        job.setInput(new ReviewJobInput(
                Objects.requireNonNull(work.item().getId()),
                List.of(new ReviewAssignmentId(
                        review.getId(),
                        work.practice().getId(),
                        Objects.requireNonNull(work.item().getId())))));
        job.setConfigSnapshot(work.job().getConfigSnapshot());
        job.setTraceId(job.getId().toString().replace("-", ""));
        manager.persist(RuntimeJobTestData.persistRun(jdbc, job));
        manager.flush();
        return new Work(work.practice(), work.item(), review, job);
    }

    @Transactional
    public Result result(Work work, long developerId, String summary) {
        return result(work, developerId, summary, null);
    }

    @Transactional
    public Result resultWithProblem(Work work, long developerId, String summary, String problemText) {
        return result(work, developerId, summary, problemText);
    }

    private Result result(Work work, long developerId, String summary, @Nullable String problemText) {
        var manager = Objects.requireNonNull(entities);
        long existing = manager.createQuery(
                        "SELECT count(r) FROM Result r WHERE r.workspaceId=:workspace AND r.reviewId=:review AND"
                                + " r.practiceId=:practice AND r.itemId=:item",
                        Long.class)
                .setParameter("workspace", work.review().getWorkspaceId())
                .setParameter("review", work.review().getId())
                .setParameter("practice", work.practice().getId())
                .setParameter("item", work.item().getId())
                .getSingleResult();
        if (existing != 0) work = forkReview(work);
        jdbc.update(
                "INSERT INTO"
                        + " membership(workspace_id,account_id,role,hidden,review_selected,public_activity_seen,joined_at)"
                        + " VALUES (?,?,'MEMBER',false,false,false,CURRENT_TIMESTAMP) ON CONFLICT DO NOTHING",
                work.review().getWorkspaceId(),
                developerId);
        var at = Instant.now();
        var assignment = Objects.requireNonNull(manager.find(
                ReviewPractice.class,
                new ReviewPractice.Id(work.review().getId(), work.practice().getId())));
        var frozen = manager.find(
                ReviewItem.class,
                new ReviewItem.Id(
                        work.review().getId(),
                        work.practice().getId(),
                        Objects.requireNonNull(work.item().getId())));
        if (frozen == null) {
            frozen = ReviewItem.builder()
                    .workspaceId(work.review().getWorkspaceId())
                    .reviewId(work.review().getId())
                    .practiceId(work.practice().getId())
                    .itemId(Objects.requireNonNull(work.item().getId()))
                    .itemKind(work.item().getKind().value())
                    .itemPath(work.item().getPath())
                    .itemVersion(work.review().getItemVersion())
                    .state(ReviewItemState.LISTED)
                    .jobId(work.job().getId())
                    .build();
            manager.persist(frozen);
        }
        manager.flush();
        jdbc.update(
                """
                UPDATE result SET ended_at=?, end_reason=?
                WHERE workspace_id=? AND practice_id=? AND item_id=? AND person_account_id=? AND ended_at IS NULL
                """,
                Timestamp.from(at),
                ResultEndReason.REPLACED.name(),
                work.review().getWorkspaceId(),
                work.practice().getId(),
                work.item().getId(),
                developerId);
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(work.review().getWorkspaceId())
                .reviewId(work.review().getId())
                .practiceId(work.practice().getId())
                .practiceVersionId(assignment.getPracticeVersionId())
                .itemId(Objects.requireNonNull(work.item().getId()))
                .itemKind(work.item().getKind().value())
                .itemPath(work.item().getPath())
                .itemVersion(Objects.requireNonNull(frozen.getItemVersion()))
                .developerId(developerId)
                .outcome(problemText == null ? ResultOutcome.MET : ResultOutcome.NOT_MET)
                .summary(summary)
                .facts(mapper.valueToTree(WorkflowFacts.empty()))
                .evidence(mapper.valueToTree(new ResultEvidence(List.of(), null, null, List.of())))
                .recordedAt(Instant.now())
                .build();
        manager.persist(result);
        manager.flush();
        if (problemText != null) {
            jdbc.update(
                    """
                    INSERT INTO problem(id,workspace_id,result_id,position,severity,summary,explanation,citations,basis)
                    VALUES (?,?,?,0,'MINOR',?,?,?::jsonb,?::jsonb)
                    """,
                    UUID.randomUUID(),
                    result.getWorkspaceId(),
                    result.getId(),
                    problemText,
                    problemText,
                    "[{\"path\":\"context/conversation.json\",\"startLine\":1,\"endLine\":1}]",
                    mapper.writeValueAsString(Map.of(
                            "type",
                            "duty",
                            "criterionQuote",
                            "Cover failures",
                            "event",
                            0,
                            "explanation",
                            problemText)));
        }
        frozen.judge();
        frozen.setAttemptedAt(Instant.now());
        assignment.finish();
        ReviewJobFixtures.withStatus(work.job(), ReviewJobStatus.COMPLETED);
        work.job().setProcessingStatus(ProcessingStatus.DONE);
        work.job().setCompletedAt(Instant.now());
        manager.merge(work.job());
        RuntimeJobTestData.persistRun(jdbc, work.job());
        work.review().end(ReviewStatus.COMPLETE, null, Instant.now());
        work.review().setAdmittedAt(result.getRecordedAt());
        manager.merge(work.review());
        manager.flush();
        return result;
    }

    /**
     * A person whose words the result's capture copied, as admission records them from the receipt of the result's job.
     */
    public void copied(Result result, PersonCopyIdentity person) {
        jdbc.update(
                """
                INSERT INTO review_item_copied_identity
                    (workspace_id,review_id,practice_id,item_id,provider_type,provider_origin,subject,team_id,
                     only_named,made_change)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getPracticeId(),
                result.getItemId(),
                person.providerType(),
                person.providerOrigin(),
                person.subject(),
                person.teamId(),
                person.onlyNamed(),
                person.madeChange());
    }

    @Transactional
    public Feedback feedback(Result result, FeedbackDestination destination, FeedbackState state, String body) {
        return feedback(result, destination, state, body, Instant.now());
    }

    @Transactional
    public Feedback feedback(
            Result result, FeedbackDestination destination, FeedbackState state, String body, Instant now) {
        var manager = Objects.requireNonNull(entities);
        var feedback = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(result.getWorkspaceId())
                .reviewId(result.getReviewId())
                .itemKind(Objects.requireNonNull(manager.find(Item.class, result.getItemId()))
                        .getKind()
                        .value())
                .itemId(result.getItemId())
                .developerId(Objects.requireNonNull(result.getDeveloperId()))
                .destination(destination)
                .state(state)
                .body(body)
                .createdAt(now)
                .deliveredAt(state == FeedbackState.DELIVERED ? now : null)
                .build();
        manager.persist(feedback);
        manager.persist(TextSource.builder()
                .id(UUID.randomUUID())
                .workspaceId(result.getWorkspaceId())
                .feedbackId(feedback.getId())
                .resultId(result.getId())
                .developerId(Objects.requireNonNull(result.getDeveloperId()))
                .ordinal(0)
                .build());
        manager.flush();
        return feedback;
    }
}
