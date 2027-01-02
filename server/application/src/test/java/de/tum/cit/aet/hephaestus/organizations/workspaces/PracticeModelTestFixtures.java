package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.TextSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.DutyBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.admission.AdmittedResultFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.PracticeKinds;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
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
    private final ItemIndexService index;
    private final StoredChecks stored;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @PersistenceContext
    private @Nullable EntityManager entities;

    /** @param job what an earlier release left on the review item for the job that worked on it */
    public record Work(Practice practice, Item item, Review review, UUID job) {}

    @Transactional
    public Work work(Workspace workspace, String slug, String kind, long nativeId) {
        return work(workspace, slug, kind, nativeId, ReviewAudience.PERSONAL);
    }

    /** As above, reviewed for {@code audience}. */
    @Transactional
    public Work work(Workspace workspace, String slug, String kind, long nativeId, ReviewAudience audience) {
        return work(workspace, slug, kind, nativeId, audience, null);
    }

    /** Persist the importing connection with the item when the source has one. */
    @Transactional
    public Work work(
            Workspace workspace,
            String slug,
            String kind,
            long nativeId,
            ReviewAudience audience,
            @Nullable Long connectionId) {
        var itemKind = new ItemKind(kind);
        ItemRef selected;
        if (itemKind.isCapturedWork()) {
            index.submit(workspace.getId(), itemKind, nativeId);
            selected = WorkspaceTestFixtures.readInWorkspace(
                    jdbc,
                    workspace.getId(),
                    ignored -> index.findSubmission(workspace.getId(), kind, nativeId)
                            .orElseThrow());
        } else {
            long owner = connectionId == null ? WorkFixtures.active(workspace.getId(), itemKind) : connectionId;
            selected = WorkFixtures.supply(workspace.getId(), owner, itemKind, Long.toString(nativeId), null);
        }
        return work(workspace, slug, selected, audience);
    }

    @Transactional
    public Work work(Workspace workspace, String slug, ItemRef selected) {
        return work(workspace, slug, selected, ReviewAudience.PERSONAL);
    }

    @Transactional
    public Work work(Workspace workspace, String slug, ItemRef selected, ReviewAudience audience) {
        var manager = Objects.requireNonNull(entities);
        var itemKind = selected.kind();
        if (workspace.getId() != selected.workspaceId())
            throw new IllegalArgumentException("The selected work belongs to another workspace.");
        var item = WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                selected.workspaceId(),
                ignored -> Objects.requireNonNull(manager.find(Item.class, selected.itemId())));
        if (item.getWorkspaceId() != selected.workspaceId() || !itemKind.equals(item.getKind()))
            throw new IllegalArgumentException("The selected work does not match the stored item.");
        var definition = DefinitionTestFixtures.withCommentAtPlace(
                DefinitionTestFixtures.withReviewOn(
                        DefinitionTestFixtures.definition(itemKind, slug, "Check the retained fixture work.", null),
                        new ReviewOn(List.of(), Map.of())),
                false);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(), slug, PracticeKinds.of(itemKind), definition, null, 0, null));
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
                .status(ReviewPracticeStatus.READY)
                .method(new ReviewMethod(1, digest, models))
                .build());
        manager.flush();
        return new Work(practice, item, review, UUID.randomUUID());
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
                .status(ReviewPracticeStatus.READY)
                .method(original.getMethod())
                .build());
        manager.flush();
        return new Work(work.practice(), work.item(), review, UUID.randomUUID());
    }

    @Transactional
    public ReviewCheck check(Work work, long developerId, String summary) {
        return check(work, developerId, summary, null);
    }

    @Transactional
    public ReviewCheck checkWithProblem(Work work, long developerId, String summary, String problemText) {
        return check(work, developerId, summary, problemText);
    }

    private ReviewCheck check(Work work, long developerId, String summary, @Nullable String problemText) {
        var manager = Objects.requireNonNull(entities);
        long existing = manager.createQuery(
                        "SELECT count(r) FROM ReviewCheck r WHERE r.workspaceId=:workspace AND r.reviewId=:review AND"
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
                        + " membership(workspace_id,account_id,role,hidden,review_selected,joined_at)"
                        + " VALUES (?,?,'MEMBER',false,false,CURRENT_TIMESTAMP) ON CONFLICT DO NOTHING",
                work.review().getWorkspaceId(),
                developerId);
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
                    .itemVersion(work.review().getItemVersion())
                    .state(ReviewItemState.LISTED)
                    .build();
            manager.persist(frozen);
        }
        manager.flush();
        var problems = problemText == null
                ? List.<ProblemCandidate>of()
                : List.of(new ProblemCandidate(
                        0,
                        null,
                        Severity.MINOR,
                        problemText,
                        problemText,
                        List.of(AdmittedResultFixtures.citation("scm.pull-request.core")),
                        new DutyBasis("Cover failures", 0, problemText),
                        null));
        var check = stored.store(
                work.review().getWorkspaceId(),
                work.review().getId(),
                work.item().getKind().value(),
                new CheckCandidate(
                        work.practice().getId(),
                        Objects.requireNonNull(assignment.getPracticeVersionId()),
                        Objects.requireNonNull(work.item().getId()),
                        Objects.requireNonNull(frozen.getItemVersion()),
                        About.account(developerId, AboutRole.AUTHOR.name()),
                        problemText == null ? CheckOutcome.MET : CheckOutcome.NOT_MET,
                        summary,
                        summary,
                        new CheckEvidence(List.of(), null, null, List.of()),
                        null,
                        WorkflowFacts.empty(),
                        problems),
                null,
                Instant.now());
        frozen.judge();
        frozen.setAttemptedAt(Instant.now());
        assignment.finish();
        work.review().end(ReviewStatus.COMPLETE, null, Instant.now());
        work.review().setAdmittedAt(check.getRecordedAt());
        manager.merge(work.review());
        manager.flush();
        return check;
    }

    /**
     * A person whose words the check's capture copied, as admission records them.
     */
    @Transactional
    public void copied(ReviewCheck check, PersonCopyIdentity person) {
        jdbc.update(
                """
                INSERT INTO review_item_copied_identity
                    (workspace_id,review_id,practice_id,item_id,provider_type,server_id,subject,team_id,
                     only_named,made_change)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """,
                check.getWorkspaceId(),
                check.getReviewId(),
                check.getPracticeId(),
                check.getItemId(),
                person.providerType(),
                person.serverId(),
                person.subject(),
                person.teamId(),
                person.onlyNamed(),
                person.madeChange());
    }

    /** A response belongs to one Finding, even after its delivery is withdrawn. */
    public static UUID response(JdbcTemplate rows, ReviewCheck check, String comment) {
        UUID id = UUID.randomUUID();
        int written = rows.update("""
                INSERT INTO feedback_response(id, workspace_id, feedback_id, resolution, comment)
                SELECT ?, workspace_id, id, 'DISAGREE', ? FROM finding
                WHERE workspace_id=? AND check_id=?
                """, id, comment, check.getWorkspaceId(), check.getId());
        if (written != 1) throw new IllegalStateException("Expected a single Finding.");
        return id;
    }

    @Transactional
    public Feedback feedback(ReviewCheck check, FeedbackDestination destination, FeedbackState state, String body) {
        return feedback(check, destination, state, body, Instant.now());
    }

    @Transactional
    public Feedback feedback(
            ReviewCheck check, FeedbackDestination destination, FeedbackState state, String body, Instant now) {
        var manager = Objects.requireNonNull(entities);
        var feedback = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(check.getWorkspaceId())
                .reviewId(check.getReviewId())
                .itemKind(WorkspaceTestFixtures.readInWorkspace(
                                jdbc,
                                check.getWorkspaceId(),
                                ignored -> Objects.requireNonNull(manager.find(Item.class, check.getItemId())))
                        .getKind()
                        .value())
                .itemId(check.getItemId())
                .developerId(Objects.requireNonNull(check.getAboutAccountId()))
                .destination(destination)
                .state(state)
                .body(body)
                .createdAt(now)
                .deliveredAt(state == FeedbackState.DELIVERED ? now : null)
                .build();
        manager.persist(feedback);
        manager.persist(TextSource.builder()
                .id(UUID.randomUUID())
                .workspaceId(check.getWorkspaceId())
                .feedbackId(feedback.getId())
                .checkId(check.getId())
                .developerId(Objects.requireNonNull(check.getAboutAccountId()))
                .ordinal(0)
                .build());
        manager.flush();
        return feedback;
    }
}
