package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceiptStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@TestComponent
@RequiredArgsConstructor
public class ReviewAdmissionData {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository practices;
    private final ReviewItemRepository items;
    private final JsonMapper json;
    private final JdbcClient jdbc;
    private final PracticeVersionService versions;
    private final ReviewIntegrationData resultData;

    public record Pending(
            ReviewIntegrationData.Scenario scenario,
            Review review,
            UUID jobId,
            @Nullable Long developerId) {}

    @Transactional
    public Pending pending(ReviewIntegrationData.Scenario scenario, Instant orderedAt, @Nullable Long developerId) {
        return pending(scenario, orderedAt, developerId, "item-version-" + UUID.randomUUID());
    }

    @Transactional
    public Pending pending(
            ReviewIntegrationData.Scenario scenario,
            Instant orderedAt,
            @Nullable Long developerId,
            String itemVersion) {
        return pending(scenario, orderedAt, developerId, itemVersion, ReviewOrigin.REQUEST);
    }

    @Transactional
    public Pending pending(
            ReviewIntegrationData.Scenario scenario,
            Instant orderedAt,
            @Nullable Long developerId,
            String itemVersion,
            ReviewOrigin origin) {
        return pending(scenario, orderedAt, developerId, itemVersion, origin, null);
    }

    /** A pending review that {@code setup} started, or no setup when it is null. */
    @Transactional
    public Pending pending(
            ReviewIntegrationData.Scenario scenario,
            Instant orderedAt,
            @Nullable Long developerId,
            String itemVersion,
            ReviewOrigin origin,
            @Nullable UUID setup) {
        return pending(
                scenario,
                orderedAt,
                developerId,
                itemVersion,
                origin,
                setup,
                requester(scenario, origin),
                ReviewVersionKind.ITEM_REVISION,
                NoSetupAudience.of(origin == ReviewOrigin.TRIAL ? ReviewKind.TRIAL : ReviewKind.ITEM),
                null,
                resultData.capturedSources(scenario));
    }

    /**
     * A pending review created with its kind of version and audience, as a setup creates it. A review keeps both, so no
     * test changes them later. It names no requester.
     */
    @Transactional
    public Pending pending(
            ReviewIntegrationData.Scenario scenario,
            String itemVersion,
            ReviewOrigin origin,
            ReviewVersionKind versionKind,
            ReviewAudience audience,
            @Nullable UUID team) {
        return pending(
                scenario,
                Instant.now(),
                null,
                itemVersion,
                origin,
                null,
                null,
                versionKind,
                audience,
                team,
                resultData.capturedSources(scenario));
    }

    /**
     * A pending review whose capture recorded only the sources of its practice, as the product's capture does. Each
     * check of a result's freshness reads the recorded sources again, so it then reads these alone.
     */
    @Transactional
    public Pending pendingOnDeclaredSources(
            ReviewIntegrationData.Scenario scenario,
            Instant orderedAt,
            @Nullable Long developerId,
            String itemVersion,
            ReviewOrigin origin) {
        return pending(
                scenario,
                orderedAt,
                developerId,
                itemVersion,
                origin,
                null,
                requester(scenario, origin),
                ReviewVersionKind.ITEM_REVISION,
                NoSetupAudience.of(origin == ReviewOrigin.TRIAL ? ReviewKind.TRIAL : ReviewKind.ITEM),
                null,
                resultData.declaredSources(scenario));
    }

    /** ck_review_origin_links: only a requested review or a trial names who started it. */
    private static @Nullable Long requester(ReviewIntegrationData.Scenario scenario, ReviewOrigin origin) {
        return origin == ReviewOrigin.REQUEST || origin == ReviewOrigin.TRIAL
                ? scenario.account().getId()
                : null;
    }

    private Pending pending(
            ReviewIntegrationData.Scenario scenario,
            Instant orderedAt,
            @Nullable Long developerId,
            String itemVersion,
            ReviewOrigin origin,
            @Nullable UUID setup,
            @Nullable Long requestedBy,
            ReviewVersionKind versionKind,
            ReviewAudience audience,
            @Nullable UUID team,
            JsonNode capturedSources) {
        var now = Instant.now();
        var review = reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .setupId(setup)
                .lineageSetupId(setup)
                .workspaceId(scenario.workspace().getId())
                .itemId(scenario.item().getId())
                .kind(origin == ReviewOrigin.TRIAL ? ReviewKind.TRIAL : ReviewKind.ITEM)
                .origin(origin)
                .requestedById(requestedBy)
                .versionKind(versionKind)
                .audience(audience)
                .audienceTeamId(team)
                .status(ReviewStatus.RUNNING)
                .itemVersion(itemVersion)
                .createdAt(now)
                .orderedAt(orderedAt)
                .build());
        var slots = List.of(new BoundModelSlot(
                "review",
                ModelKind.CHAT,
                new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of())));
        var digest = jdbc.sql("SELECT review_model_digest(CAST(:models AS jsonb))")
                .param("models", json.writeValueAsString(slots))
                .query(String.class)
                .single();
        practices.saveAndFlush(ReviewPractice.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(review.getId())
                .practiceId(scenario.practice().getId())
                .practiceVersionId(scenario.practice().getCurrentVersion().getId())
                .level(PracticeLevel.ITEM)
                .status(ReviewPracticeStatus.READY)
                .captureDecision(capturedSources)
                .itemsListed(1)
                .listingComplete(true)
                .method(new ReviewMethod(1, digest, slots))
                .build());
        var job = UUID.randomUUID();
        var input = Map.of(
                "itemId",
                scenario.item().getId(),
                "assignments",
                List.of(new ReviewAssignmentId(
                        review.getId(),
                        scenario.practice().getId(),
                        scenario.item().getId())));
        jdbc.sql(
                        "INSERT INTO"
                                + " review_job(id,review_id,workspace_id,status,run_id,attempt,processing_status,trace_id,input,config_snapshot,submitted_at,started_at)"
                                + " VALUES(:id,:review,:ws,'RUNNING',:run,(SELECT lease_epoch-1 FROM agent_run WHERE id=:run),'PENDING',:trace,CAST(:input AS jsonb),'{}'::jsonb,:at,:at)")
                .param("id", job)
                .param("run", RuntimeJobTestData.insertRun(jdbc, review.getWorkspaceId(), review.getId(), "RUNNING", 0))
                .param("review", review.getId())
                .param("ws", review.getWorkspaceId())
                .param("trace", job.toString().replace("-", ""))
                .param("at", Timestamp.from(now))
                .param("input", json.writeValueAsString(input))
                .update();
        var detail = json.createObjectNode();
        if (developerId == null) detail.putNull("developerId");
        else detail.put("developerId", developerId);
        items.saveAndFlush(ReviewItem.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(review.getId())
                .practiceId(scenario.practice().getId())
                .itemId(scenario.item().getId())
                .itemVersion(review.getItemVersion())
                .jobId(job)
                .detail(detail)
                .build());
        return new Pending(scenario, review, job, developerId);
    }

    /** Adds another practice to the pending review, withheld for {@code reason} without running. */
    @Transactional
    public void withheld(Pending pending, String reason) {
        var scenario = pending.scenario();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "s5-withheld-" + UUID.randomUUID().toString().substring(0, 8),
                scenario.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenario.account().getId()));
        var pinned = practices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        scenario.workspace().getId(),
                        pending.review().getId(),
                        scenario.practice().getId())
                .orElseThrow();
        practices.saveAndFlush(ReviewPractice.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(pending.review().getId())
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .level(PracticeLevel.ITEM)
                .status(ReviewPracticeStatus.WITHHELD)
                .reason(reason)
                .itemsListed(1)
                .listingComplete(true)
                .method(pinned.getMethod())
                .build());
        items.saveAndFlush(ReviewItem.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(pending.review().getId())
                .practiceId(practice.getId())
                .itemId(scenario.item().getId())
                .itemVersion(pending.review().getItemVersion())
                .state(ReviewItemState.WITHHELD)
                .reason(reason)
                .detail(json.createObjectNode())
                .build());
    }

    /** Adds {@code practice} at its current version to the pending review and to its job, still listed. */
    @Transactional
    public void assigned(Pending pending, Practice practice) {
        var scenario = pending.scenario();
        var pinned = practices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        scenario.workspace().getId(),
                        pending.review().getId(),
                        scenario.practice().getId())
                .orElseThrow();
        practices.saveAndFlush(ReviewPractice.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(pending.review().getId())
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .level(PracticeLevel.ITEM)
                .status(ReviewPracticeStatus.READY)
                .itemsListed(1)
                .listingComplete(true)
                .method(pinned.getMethod())
                .build());
        jdbc.sql(
                        "UPDATE review_job SET input=jsonb_set(input,'{assignments}',input->'assignments' || CAST(:id AS jsonb))"
                                + " WHERE workspace_id=:ws AND id=:job")
                .param(
                        "id",
                        json.writeValueAsString(List.of(new ReviewAssignmentId(
                                pending.review().getId(),
                                practice.getId(),
                                scenario.item().getId()))))
                .param("ws", pending.review().getWorkspaceId())
                .param("job", pending.jobId())
                .update();
        var detail = json.createObjectNode();
        if (pending.developerId() == null) detail.putNull("developerId");
        else detail.put("developerId", pending.developerId());
        items.saveAndFlush(ReviewItem.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(pending.review().getId())
                .practiceId(practice.getId())
                .itemId(scenario.item().getId())
                .itemVersion(pending.review().getItemVersion())
                .jobId(pending.jobId())
                .detail(detail)
                .build());
    }

    @Transactional
    public void running(Pending pending, int attempt) {
        if (attempt < 0) throw new IllegalArgumentException("An attempt must be nonnegative.");
        long workspaceId = pending.review().getWorkspaceId();
        UUID previous = jdbc.sql("SELECT run_id FROM review_job WHERE workspace_id=:ws AND id=:id")
                .param("ws", workspaceId)
                .param("id", pending.jobId())
                .query(UUID.class)
                .single();
        // The job's run as the claim of this attempt left it: leased under its number.
        UUID run =
                RuntimeJobTestData.insertRun(jdbc, workspaceId, pending.review().getId(), "RUNNING", attempt);
        jdbc.sql(
                        "UPDATE review_job SET status='RUNNING',completed_at=NULL,cancellation_reason=NULL,run_id=:run,attempt=:attempt WHERE workspace_id=:ws AND id=:id")
                .param("run", run)
                .param("attempt", attempt)
                .param("ws", workspaceId)
                .param("id", pending.jobId())
                .update();
        jdbc.sql("DELETE FROM agent_run WHERE id=:id").param("id", previous).update();
    }

    @Transactional
    public void removeRuntime(Pending pending) {
        jdbc.sql("UPDATE review_item SET job_id=NULL WHERE workspace_id=:ws AND job_id=:job")
                .param("ws", pending.review().getWorkspaceId())
                .param("job", pending.jobId())
                .update();
        jdbc.sql("DELETE FROM review_job WHERE workspace_id=:ws AND id=:job")
                .param("ws", pending.review().getWorkspaceId())
                .param("job", pending.jobId())
                .update();
    }

    public ResultCandidate candidate(Pending pending, ResultOutcome outcome) {
        long versionId = Objects.requireNonNull(
                pending.scenario().practice().getCurrentVersion().getId());
        var source = new SourceKind("scm.pull-request.diff");
        var digest = ProblemComparison.sha256("changed();");
        var citation = new EvidenceCitation(
                source,
                "inputs/sources/scm/diff.patch",
                "src/Main.java",
                CitationSide.NEW,
                "commit-1",
                1,
                1,
                "changed();",
                new CitationProof(CitationVerificationStatus.VERIFIED, digest, digest),
                null);
        var problem = new ProblemCandidate(
                0,
                "problem-1",
                Severity.MAJOR,
                "Check the changed branch",
                "The captured change introduces the problem.",
                List.of(citation),
                new IntroducedBasis(0, "The problem is introduced here."),
                "Correct the changed branch.");
        return new ResultCandidate(
                pending.scenario().practice().getId(),
                versionId,
                pending.scenario().item().getId(),
                Objects.requireNonNull(pending.review().getItemVersion()),
                pending.developerId(),
                outcome,
                "Recorded result",
                "The captured work supports this result.",
                new ResultEvidence(
                        List.of(citation),
                        null,
                        outcome == ResultOutcome.DOES_NOT_APPLY
                                ? new InapplicabilityWarrant(
                                        List.of(source),
                                        "This practice requires a matching change.",
                                        "The captured work has no matching change.",
                                        null)
                                : null,
                        outcome == ResultOutcome.COULD_NOT_DETERMINE
                                ? List.of(new OpenQuestion(
                                        "Does the changed branch cover this case?",
                                        "A focused execution would settle it.",
                                        null))
                                : List.of()),
                null,
                new HostCoverage(
                        true,
                        List.of(),
                        1,
                        0,
                        0,
                        List.of(new ReadReceipt(
                                source,
                                "inputs/sources/scm/diff.patch",
                                "src/Main.java",
                                pending.review().getItemVersion(),
                                ReadReceiptStatus.COMPLETE,
                                digest,
                                1,
                                1,
                                null,
                                null))),
                outcome == ResultOutcome.NOT_MET ? List.of(problem) : List.of());
    }
}
