package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.reviews.check.CheckAdmission;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Admits the judgment of one target: into the report of a test, or as the official check of a review. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class RunAdmission {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository practices;
    private final ReviewItemRepository items;
    private final FeedbackModeQuery modes;
    private final CheckAdmission admission;
    private final JsonMapper json;
    private final Clock clock;
    private final PinnedEvidence pins;

    /** Returns the ID of the official check, or null for a test. The caller holds the locks of the run. */
    @Nullable
    UUID admit(RunAuthority.Locked locked, ReviewTarget target, RunJudgment evidence, JsonNode judgment) {
        var review = locked.review();
        long ws = review.getWorkspaceId();
        var candidate = evidence.candidate(target, locked.assignment(target), judgment);
        var practice = practices.lockAssignments(ws, review.getId()).stream()
                .filter(p -> p.getPracticeId() == target.getPracticeId())
                .findFirst()
                .orElseThrow();
        var item = items.lockAssignment(ws, review.getId(), target.getPracticeId(), target.getItemId())
                .orElseThrow();
        var now = clock.instant();
        if (review.getAdmittedAt() == null) review.setAdmittedAt(now);
        if (review.getKind() == ReviewKind.TRIAL) {
            require(item.getState() == ReviewItemState.LISTED || item.getState() == ReviewItemState.TRIED, "stale");
            // The start of a test names no known problem.
            require(candidate.problems().stream().allMatch(problem -> problem.known() == null), "invalid");
            var report = review.getReport() == null
                    ? TrialReport.empty()
                    : json.treeToValue(Objects.requireNonNull(review.getReport()), TrialReport.class);
            review.setReport(json.valueToTree(report.with(candidate)));
            if (item.getState() == ReviewItemState.LISTED) item.tried();
            return null;
        }
        require(item.getState() == ReviewItemState.LISTED || item.getState() == ReviewItemState.JUDGED, "stale");
        if (practice.getSealedFeedbackMode() == null)
            practice.setSealedFeedbackMode(modes.effectiveModes(ws, List.of(target.getPracticeId()))
                    .getOrDefault(target.getPracticeId(), FeedbackMode.OFF));
        var workflow = locked.run().getVersion();
        var admitted = admission.admit(
                ws,
                review,
                new CheckAdmission.Closed(
                        candidate,
                        target.getId(),
                        target.getRunId(),
                        text(workflow, "workflow"),
                        Long.parseLong(text(workflow, "id")),
                        null,
                        evidence.captured(),
                        evidence.receipts()),
                now);
        var check = admitted.check();
        require(admitted.findings().size() == evidence.findings().size(), "invalid");
        for (int i = 0; i < admitted.findings().size(); i++) {
            pins.keepFinding(
                    ws,
                    review.getId(),
                    Objects.requireNonNull(review.getRuntimeManifestId()),
                    admitted.findings().get(i),
                    evidence.findings().get(i));
        }
        if (item.getState() == ReviewItemState.LISTED) item.judge();
        if (review.getAudience() == ReviewAudience.BOARD
                && review.getOrigin() != ReviewOrigin.BACKFILL
                && review.getRequestedById() != null
                && admitted.lapsed() == null
                && practice.getSealedFeedbackMode() != FeedbackMode.OFF) {
            var producer = reviews.findFeedbackProducer(ws, review.getId());
            if (producer.isEmpty()) require(reviews.pinBoardFeedback(ws, review.getId()) == 1, "stale");
            else require(producer.get().equals("BOARD"), "denied");
        }
        return check.getId();
    }
}
