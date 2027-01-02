package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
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
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.admission.AdmittedResultFixtures;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@TestComponent
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeModelTestFixtures {
    private final PublishedCriteria published;
    private final ItemIndexService index;
    private final StoredChecks stored;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;

    @PersistenceContext
    private @Nullable EntityManager entities;

    /** One transaction in the workspace of the rows, as the run of a review there writes them. */
    private <T> T in(long workspace, Supplier<T> step) {
        return WorkFixtures.inWorkspace(
                workspace, () -> Objects.requireNonNull(transactions.execute(status -> step.get())));
    }

    /** @param job what an earlier release left on the review item for the job that worked on it */
    public record Work(PublishedCriteria.PracticePin practice, Item item, Review review, UUID job) {}

    public Work work(Workspace workspace, String slug, String kind, long nativeId) {
        return work(workspace, slug, kind, nativeId, ReviewAudience.PERSONAL);
    }

    /** As above, reviewed for {@code audience}. */
    public Work work(Workspace workspace, String slug, String kind, long nativeId, ReviewAudience audience) {
        return work(workspace, slug, kind, nativeId, audience, null);
    }

    /** Persist the importing connection with the item when the source has one. */
    public Work work(
            Workspace workspace,
            String slug,
            String kind,
            long nativeId,
            ReviewAudience audience,
            @Nullable Long connectionId) {
        return in(workspace.getId(), () -> stored(workspace, slug, kind, nativeId, audience, connectionId));
    }

    private Work stored(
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
        return stored(workspace, slug, selected, audience);
    }

    public Work work(Workspace workspace, String slug, ItemRef selected) {
        return work(workspace, slug, selected, ReviewAudience.PERSONAL);
    }

    public Work work(Workspace workspace, String slug, ItemRef selected, ReviewAudience audience) {
        return in(workspace.getId(), () -> stored(workspace, slug, selected, audience));
    }

    private Work stored(Workspace workspace, String slug, ItemRef selected, ReviewAudience audience) {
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
        var entry = published.pin(workspace.getId(), slug);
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
                .practiceId(entry.id())
                .practiceVersionId(entry.versionId())
                .status(ReviewPracticeStatus.READY)
                .method(new ReviewMethod(1, digest, models))
                .build());
        manager.flush();
        return new Work(entry, item, review, UUID.randomUUID());
    }

    public Work forkReview(Work work) {
        return in(work.review().getWorkspaceId(), () -> forked(work));
    }

    private Work forked(Work work) {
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
                new ReviewPractice.Id(work.review().getId(), work.practice().id())));
        manager.persist(ReviewPractice.builder()
                .workspaceId(review.getWorkspaceId())
                .reviewId(review.getId())
                .practiceId(work.practice().id())
                .practiceVersionId(original.getPracticeVersionId())
                .status(ReviewPracticeStatus.READY)
                .method(original.getMethod())
                .build());
        manager.flush();
        return new Work(work.practice(), work.item(), review, UUID.randomUUID());
    }

    public ReviewCheck check(Work work, long developerId, String summary) {
        return in(work.review().getWorkspaceId(), () -> check(work, developerId, summary, null));
    }

    public ReviewCheck checkWithProblem(Work work, long developerId, String summary, String problemText) {
        return in(work.review().getWorkspaceId(), () -> check(work, developerId, summary, problemText));
    }

    private ReviewCheck check(Work work, long developerId, String summary, @Nullable String problemText) {
        var manager = Objects.requireNonNull(entities);
        long existing = manager.createQuery(
                        "SELECT count(r) FROM ReviewCheck r WHERE r.workspaceId=:workspace AND r.reviewId=:review AND"
                                + " r.practiceId=:practice AND r.itemId=:item",
                        Long.class)
                .setParameter("workspace", work.review().getWorkspaceId())
                .setParameter("review", work.review().getId())
                .setParameter("practice", work.practice().id())
                .setParameter("item", work.item().getId())
                .getSingleResult();
        if (existing != 0) work = forked(work);
        jdbc.update(
                "INSERT INTO"
                        + " membership(workspace_id,account_id,role,hidden,review_selected,joined_at)"
                        + " VALUES (?,?,'MEMBER',false,false,CURRENT_TIMESTAMP) ON CONFLICT DO NOTHING",
                work.review().getWorkspaceId(),
                developerId);
        var assignment = Objects.requireNonNull(manager.find(
                ReviewPractice.class,
                new ReviewPractice.Id(work.review().getId(), work.practice().id())));
        var frozen = manager.find(
                ReviewItem.class,
                new ReviewItem.Id(
                        work.review().getId(),
                        work.practice().id(),
                        Objects.requireNonNull(work.item().getId())));
        if (frozen == null) {
            frozen = ReviewItem.builder()
                    .workspaceId(work.review().getWorkspaceId())
                    .reviewId(work.review().getId())
                    .practiceId(work.practice().id())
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
                        work.practice().id(),
                        work.practice().versionId(),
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
    public void copied(ReviewCheck check, PersonCopyIdentity person) {
        in(
                check.getWorkspaceId(),
                () -> jdbc.update(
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
                        person.madeChange()));
    }

    /** A response to what was said in private belongs to one Finding, even after its delivery is withdrawn. */
    public static UUID response(JdbcTemplate rows, ReviewCheck check, String comment) {
        return response(rows, check.getWorkspaceId(), check.getId(), comment);
    }

    /** The response of the person that this check is about. */
    public static UUID response(JdbcTemplate rows, long workspace, UUID check, String comment) {
        UUID id = UUID.randomUUID();
        // One connection, so that the statements share a transaction and with it the workspace that opens their rows.
        rows.execute((ConnectionCallback<UUID>) connection -> {
            var jdbc = JdbcClient.create(new SingleConnectionDataSource(connection, true));
            AnswerRows.inWorkspace(jdbc, workspace, () -> respond(jdbc, id, workspace, check, comment));
            return id;
        });
        return id;
    }

    private static void respond(JdbcClient jdbc, UUID id, long workspace, UUID check, String comment) {
        var seen = jdbc.sql("""
                SELECT c.review_id, c.practice_id, c.item_id, c.revision, c.about_account_id AS account_id,
                       c.recorded_at, f.id AS finding_id,
                       EXISTS (SELECT FROM reviews.finding_version v WHERE v.workspace_id=c.workspace_id AND v.id=f.id)
                           AS stored
                FROM review_check c JOIN finding f ON f.workspace_id=c.workspace_id AND f.check_id=c.id
                WHERE c.workspace_id=:ws AND c.id=:check
                """)
                .param("ws", workspace)
                .param("check", check)
                .query(Seen.class)
                .single();
        // The version that the review stored has the id of the Finding of this check.
        if (!seen.stored()) {
            AnswerRows.store(
                    jdbc,
                    workspace,
                    seen.reviewId(),
                    seen.itemId(),
                    seen.revision(),
                    new AnswerRows.Said(check, seen.findingId(), seen.findingId(), List.of(seen.accountId())),
                    "comment",
                    "1",
                    "The work does not say why.",
                    seen.recordedAt());
            AnswerRows.quotesWriters(jdbc, workspace, seen.reviewId(), seen.practiceId(), seen.findingId());
        }
        jdbc.sql("""
                INSERT INTO feedback_response(id, workspace_id, account_id, finding_version_id, resolution, comment)
                VALUES (:id, :ws, :account, :finding, 'NOT_APPLICABLE', :comment)
                """)
                .param("id", id)
                .param("ws", workspace)
                .param("account", seen.accountId())
                .param("finding", seen.findingId())
                .param("comment", comment)
                .update();
    }

    private record Seen(
            UUID reviewId,
            long practiceId,
            long itemId,
            String revision,
            long accountId,
            Instant recordedAt,
            UUID findingId,
            boolean stored) {}
}
