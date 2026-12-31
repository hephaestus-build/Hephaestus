package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.result.ResultAdmission;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@TestComponent
@RequiredArgsConstructor
public class ReviewAdmissionData {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository practices;
    private final ReviewItemRepository items;
    private final ResultAdmission admission;
    private final FeedbackModeQuery modes;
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
        // ck_review_origin_links: only a requested review or a trial names who started it.
        return pending(
                scenario,
                orderedAt,
                developerId,
                itemVersion,
                origin,
                origin == ReviewOrigin.REQUEST || origin == ReviewOrigin.TRIAL
                        ? scenario.account().getId()
                        : null,
                ReviewVersionKind.ITEM_REVISION,
                DefaultAudience.of(origin == ReviewOrigin.TRIAL ? ReviewKind.TRIAL : ReviewKind.ITEM));
    }

    /**
     * A pending review created with its kind of version and audience. A review keeps both, so no test changes them
     * later. Only a requested board review and a trial of one name a requester: the scenario's account.
     */
    @Transactional
    public Pending pending(
            ReviewIntegrationData.Scenario scenario,
            String itemVersion,
            ReviewOrigin origin,
            ReviewVersionKind versionKind,
            ReviewAudience audience) {
        return pending(
                scenario,
                Instant.now(),
                null,
                itemVersion,
                origin,
                audience == ReviewAudience.BOARD && (origin == ReviewOrigin.REQUEST || origin == ReviewOrigin.TRIAL)
                        ? scenario.account().getId()
                        : null,
                versionKind,
                audience);
    }

    /** As above, about the work of {@code developerId}, so that the review may read it. */
    @Transactional
    public Pending about(ReviewIntegrationData.Scenario scenario, @Nullable Long developerId, ReviewAudience audience) {
        return pending(
                scenario,
                Instant.now(),
                developerId,
                "item-version-" + UUID.randomUUID(),
                ReviewOrigin.SCHEDULE,
                null,
                ReviewVersionKind.ITEM_REVISION,
                audience);
    }

    private Pending pending(
            ReviewIntegrationData.Scenario scenario,
            Instant orderedAt,
            @Nullable Long developerId,
            String itemVersion,
            ReviewOrigin origin,
            @Nullable Long requestedBy,
            ReviewVersionKind versionKind,
            ReviewAudience audience) {
        var now = Instant.now();
        var review = reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.workspace().getId())
                .itemId(scenario.item().getId())
                .itemKind(scenario.item().getKind().value())
                .kind(origin == ReviewOrigin.TRIAL ? ReviewKind.TRIAL : ReviewKind.ITEM)
                .origin(origin)
                .requestedById(requestedBy)
                .versionKind(versionKind)
                .audience(audience)
                .status(ReviewStatus.RUNNING)
                .itemVersion(itemVersion)
                .createdAt(now)
                .orderedAt(orderedAt)
                .build());
        practices.saveAndFlush(ReviewPractice.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(review.getId())
                .practiceId(scenario.practice().getId())
                .practiceVersionId(scenario.practice().getCurrentVersion().getId())
                .status(ReviewPracticeStatus.READY)
                .captureDecision(resultData.capturedSources(scenario))
                .method(resultData.method())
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
        var detail = copiesRecorded();
        resultData.freeze(review, developerId, scenario.practice());
        items.saveAndFlush(ReviewItem.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(review.getId())
                .practiceId(scenario.practice().getId())
                .itemId(scenario.item().getId())
                .itemKind(scenario.item().getKind().value())
                .itemVersion(review.getItemVersion())
                .jobId(job)
                .detail(detail)
                .build());
        return new Pending(scenario, review, job, developerId);
    }

    /** The record that the capture named every person whose words it copied, here nobody. */
    private ObjectNode copiesRecorded() {
        var complete = new HistoryCustody(true, false, List.of(), List.of(), List.of());
        return json.createObjectNode().set("custody", json.valueToTree(complete));
    }

    /** Freezes a cloud model of the workspace on the job, so that the rule about models has one to judge. */
    @Transactional
    public Pending onCloudModel(Pending pending) {
        var snapshot = new ConfigSnapshot(
                ConfigSnapshot.SCHEMA_VERSION,
                new FrozenModel(
                        LlmApiProtocol.OPENAI_RESPONSES,
                        "https://models.example/v1",
                        "model-1",
                        UsageFundingSource.WORKSPACE,
                        1L,
                        2L,
                        pending.review().getWorkspaceId(),
                        DataHandlingTier.CLOUD,
                        null,
                        null,
                        false),
                16000,
                1000,
                600);
        jdbc.sql("UPDATE review_job SET config_snapshot=CAST(:snapshot AS jsonb) WHERE id=:id")
                .param("snapshot", json.writeValueAsString(snapshot.toJson(json)))
                .param("id", pending.jobId())
                .update();
        return pending;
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
        withheld(pending, reason, practice);
    }

    /** Planning withheld this practice before the job received its assignments. */
    @Transactional
    public void withheld(Pending pending, String reason, Practice practice) {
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
                .status(ReviewPracticeStatus.WITHHELD)
                .reason(reason)
                .method(pinned.getMethod())
                .build());
        items.saveAndFlush(ReviewItem.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(pending.review().getId())
                .practiceId(practice.getId())
                .itemId(scenario.item().getId())
                .itemKind(scenario.item().getKind().value())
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
                .status(ReviewPracticeStatus.READY)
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
        var detail = copiesRecorded();
        resultData.freeze(pending.review(), pending.developerId(), practice);
        items.saveAndFlush(ReviewItem.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(pending.review().getId())
                .practiceId(practice.getId())
                .itemId(scenario.item().getId())
                .itemKind(scenario.item().getKind().value())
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
        resultData.openRun(pending.review());
    }

    /** Stores answers that say nothing about the text of earlier problems. */
    @Transactional
    public List<UUID> admit(Pending pending, ResultCandidate... answers) {
        return admit(pending, CapturedTextProbe.NONE, answers);
    }

    /**
     * Stores the answers as a run that closes its targets does: under the locks of the review and its items, through
     * {@link ResultAdmission}. The answers of a trial go to its report, and it has no result IDs.
     */
    @Transactional
    public List<UUID> admit(Pending pending, CapturedTextProbe captured, ResultCandidate... answers) {
        long workspace = pending.review().getWorkspaceId();
        var review = reviews.lockByIdAndWorkspaceId(pending.review().getId(), workspace)
                .orElseThrow();
        // RunAuthority.Locked.active refuses this for a run.
        if (review.getStatus().isTerminal() || review.isCancelRequested()) throw new IllegalArgumentException("stale");
        var at = Instant.now();
        var admitted = new ArrayList<UUID>();
        for (var answer : answers) {
            var item = items.lockAssignment(workspace, review.getId(), answer.practiceId(), answer.itemId())
                    .orElseThrow();
            if (review.getAdmittedAt() == null) review.setAdmittedAt(at);
            if (review.getKind() == ReviewKind.TRIAL) {
                var report = review.getReport() == null
                        ? TrialReport.empty()
                        : json.treeToValue(review.getReport(), TrialReport.class);
                review.setReport(json.valueToTree(report.with(answer)));
                if (item.getState() == ReviewItemState.LISTED) item.tried();
                continue;
            }
            var practice = practices
                    .findByWorkspaceIdAndReviewIdAndPracticeId(workspace, review.getId(), answer.practiceId())
                    .orElseThrow();
            if (practice.getSealedFeedbackMode() == null)
                practice.setSealedFeedbackMode(modes.effectiveModes(workspace, List.of(answer.practiceId()))
                        .getOrDefault(answer.practiceId(), FeedbackMode.OFF));
            var closed = new ResultAdmission.Closed(answer, null, null, null, null, null, captured);
            admitted.add(admission.admit(workspace, review, closed, at).result().getId());
            if (item.getState() == ReviewItemState.LISTED) item.judge();
        }
        return admitted;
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
                pending.developerId() == null
                        ? About.WORK
                        : resultData.about(
                                pending.developerId(), pending.scenario().practice()),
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
                WorkflowFacts.empty(),
                outcome == ResultOutcome.NOT_MET ? List.of(problem) : List.of());
    }
}
