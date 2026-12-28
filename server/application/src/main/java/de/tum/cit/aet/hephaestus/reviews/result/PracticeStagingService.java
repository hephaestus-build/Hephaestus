package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewInvocationFence;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewStagedPayloadRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.QuestionAnswersDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStagingStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeStagingService implements PracticeStagingStore {
    private final ReviewInvocationFence fence;
    private final ReviewItemRepository items;
    private final ReviewStagedPayloadRepository payloads;
    private final ResultAdmissionPolicy policy;
    private final JsonMapper json;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public Optional<StagedPractice> receipt(
            long workspaceId, UUID reviewId, UUID jobId, ReviewAssignmentId assignment) {
        if (!reviewId.equals(assignment.reviewId())) throw conflict();
        return items.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        workspaceId, reviewId, assignment.practiceId(), assignment.itemId())
                .filter(row -> jobId.equals(row.getJobId()) && row.getStagedAttempt() != null)
                .map(this::snapshot);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StagedPractice> staged(long workspaceId, UUID reviewId, UUID jobId) {
        return items
                .findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(workspaceId, reviewId, jobId)
                .stream()
                .filter(row -> row.getStagedAttempt() != null)
                .map(this::snapshot)
                .toList();
    }

    @Override
    @Transactional
    @WorkspaceAgnostic("Bounded retention of staging columns; each row joins its owning job and workspace")
    public int discardUnusable(Instant now, int limit) {
        return payloads.discardUnusable(now, limit);
    }

    @Override
    @Transactional
    public void stage(long workspaceId, UUID jobId, StagedPractice submission) {
        var assignment = submission.assignment();
        var reviewId = assignment.reviewId();
        int attempt = submission.attempt();
        String digest = submission.digest();
        ResultCandidate candidate = submission.candidate();
        JsonNode evidence = submission.evidence();
        var review = fence.lock(workspaceId, reviewId, jobId, attempt);
        if (!reviewId.equals(assignment.reviewId())) throw conflict();
        var row = items.lockAssignment(workspaceId, reviewId, assignment.practiceId(), assignment.itemId())
                .orElseThrow();
        if (!jobId.equals(row.getJobId())) throw conflict();
        if (row.getStagedAttempt() != null) {
            if (!digest.equals(snapshot(row).digest())) throw conflict();
            return;
        }
        if (candidate != null) {
            if (row.getState() != ReviewItemState.LISTED
                    || candidate.practiceId() != assignment.practiceId()
                    || candidate.itemId() != assignment.itemId()
                    || !candidate.itemVersion().equals(row.getItemVersion())) throw conflict();
            var reason = policy.assess(workspaceId, review, jobId).reason(candidate.developerId());
            var refusal = ResultAdmissionWriter.refusal(candidate);
            if (reason == null && refusal != null) reason = refusal.wireValue();
            if (reason != null) {
                row.withhold(reason);
                candidate = null;
            }
        } else if (row.getState() != ReviewItemState.WITHHELD) throw conflict();
        row.setStagedAttempt(attempt);
        row.setAttemptedAt(clock.instant());
        if (submission.stepPath() != null) {
            var detail = row.getDetail() == null
                    ? json.createObjectNode()
                    : (ObjectNode) row.getDetail().deepCopy();
            row.setDetail(detail.put("stepPath", submission.stepPath()));
        }
        // A trial keeps the answers only beside a result that staging kept. A result that the team's rule or a refusal
        // withheld, and a run that stopped, keep none: the answers say what the run found about the person's work.
        if (candidate == null && evidence.has("questions")) {
            var withoutAnswers = (ObjectNode) evidence.deepCopy();
            withoutAnswers.remove("questions");
            evidence = withoutAnswers;
        }
        var payload = json.createObjectNode().put("digest", digest);
        payload.set("candidate", json.valueToTree(candidate));
        payload.set("evidence", evidence);
        payload.put("reason", row.getReason());
        if (payloads.write(
                        workspaceId,
                        reviewId,
                        assignment.practiceId(),
                        assignment.itemId(),
                        json.writeValueAsString(payload))
                != 1) throw conflict();
        if (candidate != null) row.stage();
        if (candidate != null && review.getOrigin() == ReviewOrigin.TRIAL && evidence.has("questions")) {
            var report = review.getReport() == null
                    ? TrialReport.empty()
                    : json.treeToValue(review.getReport(), TrialReport.class);
            var kept = json.treeToValue(evidence.get("questions"), QuestionAnswersDTO.class);
            review.setReport(json.valueToTree(report.with(
                    new TrialReport.Answers(assignment.practiceId(), assignment.itemId(), kept.answers()))));
        }
    }

    @Override
    @Transactional
    public void refuseCopy(long workspaceId, UUID jobId, int attempt, ReviewAssignmentId assignment) {
        fence.lock(workspaceId, assignment.reviewId(), jobId, attempt);
        var row = items.lockAssignment(workspaceId, assignment.reviewId(), assignment.practiceId(), assignment.itemId())
                .orElseThrow();
        if (!jobId.equals(row.getJobId())) throw conflict();
        if (row.getState() != ReviewItemState.STAGED) return;
        var receipt = snapshot(row);
        row.withhold(ReviewWithholdings.COPY_AUTHORITY_UNAVAILABLE);
        var payload = json.createObjectNode().put("digest", receipt.digest());
        payload.putNull("candidate");
        payload.putObject("evidence");
        payload.put("reason", row.getReason());
        if (payloads.write(
                        workspaceId,
                        assignment.reviewId(),
                        assignment.practiceId(),
                        assignment.itemId(),
                        json.writeValueAsString(payload))
                != 1) throw conflict();
    }

    @Override
    @Transactional
    public void restart(long workspaceId, UUID reviewId, UUID jobId, int attempt) {
        fence.lock(workspaceId, reviewId, jobId, attempt);
        for (var entry : staged(workspaceId, reviewId, jobId)) {
            var id = entry.assignment();
            var row = items.lockAssignment(workspaceId, reviewId, id.practiceId(), id.itemId())
                    .orElseThrow();
            row.restartAfterCopyLoss();
            if (payloads.write(workspaceId, reviewId, id.practiceId(), id.itemId(), null) != 1) throw conflict();
        }
    }

    private StagedPractice snapshot(ReviewItem row) {
        var payload = json.readTree(payloads.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        row.getWorkspaceId(), row.getReviewId(), row.getPracticeId(), row.getItemId())
                .orElseThrow());
        return new StagedPractice(
                new ReviewAssignmentId(row.getReviewId(), row.getPracticeId(), row.getItemId()),
                Objects.requireNonNull(row.getStagedAttempt()),
                payload.path("digest").asString(),
                payload.path("candidate").isNull()
                        ? null
                        : json.treeToValue(payload.path("candidate"), ResultCandidate.class),
                payload.path("evidence"),
                row.getReason(),
                null);
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This practice no longer accepts a staged result");
    }
}
