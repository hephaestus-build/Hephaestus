package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.ai.models.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.findings.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckAdmission;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.PracticeKinds;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@TestComponent
@RequiredArgsConstructor
public class ReviewAdmissionData {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository practices;
    private final ReviewItemRepository items;
    private final CheckAdmission admission;
    private final OwnerScope owners;
    private final FeedbackModeQuery modes;
    private final JsonMapper json;
    private final PracticeVersionService versions;
    private final ReviewIntegrationData checkData;

    public record Pending(
            ReviewIntegrationData.Scenario scenario,
            Review review,
            UUID jobId,
            @Nullable Long developerId) {}

    @Transactional
    public Pending pending(ReviewIntegrationData.Scenario scenario, Instant orderedAt, @Nullable Long developerId) {
        return pending(scenario, orderedAt, developerId, checkData.revision(scenario));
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
                checkData.revision(scenario),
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
                .method(checkData.method())
                .build());
        var job = UUID.randomUUID();
        var detail = copiesRecorded();
        checkData.freeze(review, developerId, scenario.practice());
        items.saveAndFlush(ReviewItem.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(review.getId())
                .practiceId(scenario.practice().getId())
                .itemId(scenario.item().getId())
                .itemKind(scenario.item().getKind().value())
                .itemVersion(review.getItemVersion())
                .detail(detail)
                .build());
        return new Pending(scenario, review, job, developerId);
    }

    /** The record that the capture named every person whose words it copied, here nobody. */
    private ObjectNode copiesRecorded() {
        var complete = new HistoryCustody(true, false, List.of(), List.of(), List.of());
        return json.createObjectNode().set("custody", json.valueToTree(complete));
    }

    /** Adds another practice to the pending review, withheld for {@code reason} without running. */
    @Transactional
    public void withheld(Pending pending, String reason) {
        var scenario = pending.scenario();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "s5-withheld-" + UUID.randomUUID().toString().substring(0, 8),
                PracticeKinds.of(scenario.item().getKind()),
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
        var detail = copiesRecorded();
        checkData.freeze(pending.review(), pending.developerId(), practice);
        items.saveAndFlush(ReviewItem.builder()
                .workspaceId(scenario.workspace().getId())
                .reviewId(pending.review().getId())
                .practiceId(practice.getId())
                .itemId(scenario.item().getId())
                .itemKind(scenario.item().getKind().value())
                .itemVersion(pending.review().getItemVersion())
                .detail(detail)
                .build());
    }

    /** Gives the pending review its open run. */
    @Transactional
    public void running(Pending pending) {
        checkData.openRun(pending.review());
    }

    /** Stores answers that say nothing about the text of earlier problems. */
    @Transactional
    public List<UUID> admit(Pending pending, CheckCandidate... answers) {
        return admit(pending, CapturedTextProbe.NONE, answers);
    }

    /**
     * Stores the answers as a run that closes its targets does: under the locks of the review and its items, through
     * {@link CheckAdmission}. The answers of a trial go to its report, and it has no check IDs.
     */
    @Transactional
    public List<UUID> admit(Pending pending, CapturedTextProbe captured, CheckCandidate... answers) {
        long workspace = pending.review().getWorkspaceId();
        // The assignment and the feedback are flushed when the admission transaction commits.
        owners.keepWorkspaceJob(workspace);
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
            var closed = new CheckAdmission.Closed(
                    answer, null, null, null, null, null, captured, PinnedEvidence.Reads.empty());
            admitted.add(admission.admit(workspace, review, closed, at).check().getId());
            if (item.getState() == ReviewItemState.LISTED) item.judge();
        }
        return admitted;
    }

    public CheckCandidate candidate(Pending pending, CheckOutcome outcome) {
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
        return new CheckCandidate(
                pending.scenario().practice().getId(),
                versionId,
                pending.scenario().item().getId(),
                Objects.requireNonNull(pending.review().getItemVersion()),
                pending.developerId() == null
                        ? About.WORK
                        : checkData.about(
                                pending.developerId(), pending.scenario().practice()),
                outcome,
                "Recorded check",
                "The captured work supports this check.",
                new CheckEvidence(
                        List.of(citation),
                        null,
                        outcome == CheckOutcome.DOES_NOT_APPLY
                                ? new InapplicabilityWarrant(
                                        List.of(source),
                                        "This practice requires a matching change.",
                                        "The captured work has no matching change.",
                                        null)
                                : null,
                        outcome == CheckOutcome.COULD_NOT_DETERMINE
                                ? List.of(new OpenQuestion(
                                        "Does the changed branch cover this case?",
                                        "A focused execution would settle it.",
                                        null))
                                : List.of()),
                null,
                WorkflowFacts.empty(),
                outcome == CheckOutcome.NOT_MET ? List.of(problem) : List.of());
    }
}
