package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.RecordedManifest;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.StaleAttemptException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reads and saves answers while the exact attempt still owns the captured work. */
@Service
@ConditionalOnServerRole
@NamedInterface(name = "admission", propagate = false)
public class AnswerAdmission {
    private final ReviewJobRepository jobs;
    private final ReviewJobAssignments assignments;
    private final AttemptCopyReceipts receipts;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;
    private final ReviewWriteGuard writeGuard;
    private final ReviewCompletion completion;
    private final ResultAdmissionService results;

    public AnswerAdmission(
            ReviewJobRepository jobs,
            ReviewJobAssignments assignments,
            AttemptCopyReceipts receipts,
            ObjectMapper mapper,
            PlatformTransactionManager manager,
            ReviewWriteGuard writeGuard,
            ReviewCompletion completion,
            ResultAdmissionService results) {
        this.jobs = jobs;
        this.assignments = assignments;
        this.receipts = receipts;
        this.mapper = mapper;
        this.transactions = new TransactionTemplate(manager);
        this.writeGuard = writeGuard;
        this.completion = completion;
        this.results = results;
    }

    public <T> Optional<T> readAnswer(AdmissionIdentity identity, Function<ReviewJob, Supplier<T>> prepare) {
        receipts.ensureAttemptFolder(identity);
        var first = answerSnapshot(identity);
        if (!recheckRead(identity, first)) return Optional.empty();
        T answer;
        try {
            var read = prepare.apply(first);
            answer = receipts.readLiveCopy(first, read);
        } catch (RuntimeException invalid) {
            if (!recheckRead(identity, first)) return Optional.empty();
            throw invalid;
        }
        return recheckRead(identity, first) ? Optional.of(answer) : Optional.empty();
    }

    private ReviewJob answerSnapshot(AdmissionIdentity identity) {
        return jobs.findAnswerSnapshot(identity.jobId(), identity.workspaceId())
                .filter(job -> job.isHeldBy(identity.runId(), identity.attempt()))
                .orElseThrow(StaleAttemptException::new);
    }

    private boolean recheckRead(AdmissionIdentity identity, ReviewJob first) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            var held = holdAnswer(identity);
            if (held.ended()) return false;
            var current = held.job();
            requireSameCopy(first, current);
            if (current.isAdmitted()
                    || !receipts.vouchesForLiveAttempt(identity)
                    || receipts.writerRefusesAi(identity.jobId(), identity.workspaceId(), identity.attempt()))
                throw new StaleAttemptException();
            return true;
        }));
    }

    private static void requireSameCopy(ReviewJob first, ReviewJobRepository.AnswerHold current) {
        if (!first.getReviewId().equals(current.getReviewId())
                || !Objects.equals(first.getEvidenceCopyId(), current.getCopyId())) throw new StaleAttemptException();
    }

    public record PracticeEnd(
            List<ResultCandidate> results,
            @Nullable ReviewStopReason failure,
            @Nullable String message,
            @Nullable RecordedManifest manifest) {}

    @FunctionalInterface
    public interface AnswerCheck {
        Supplier<PracticeEnd> prepare(ReviewJob job, ReviewAssignmentSnapshot assignment, Set<String> earlierPaths);
    }

    private record OpenAnswer(ReviewJob job, ReviewAssignmentSnapshot assignment, UUID copy) {}

    private record CheckedAnswer(PracticeEnd end, ReviewCompletion.AnswerInputs inputs) {}

    public void saveAnswer(
            AdmissionIdentity identity, String practice, JsonNode end, Runnable requireAuthority, AnswerCheck check) {
        receipts.ensureAttemptFolder(identity);
        String digest = ProvenanceDigest.sha256Hex(mapper.writeValueAsBytes(end));
        var snapshot = answerSnapshot(identity);
        var first = transactions.execute(status -> openAnswer(identity, snapshot, practice, digest, requireAuthority));
        if (first == null) return;
        CheckedAnswer checked;
        try {
            var files = completion.answerFiles(first.job());
            var earlier = files == ReviewCompletion.AnswerFiles.NONE
                    ? Set.<String>of()
                    : completion.earlierProblemPaths(first.job(), first.assignment());
            var read = check.prepare(first.job(), first.assignment(), earlier);
            checked = receipts.readLiveCopy(first.job(), () -> {
                var result = read.get();
                return new CheckedAnswer(
                        result, completion.answerInputs(first.job(), result, files, !earlier.isEmpty()));
            });
        } catch (RuntimeException invalid) {
            // A correction may refer to this capture. Only the still-owning attempt may receive it.
            if (!Boolean.TRUE.equals(
                    transactions.execute(status -> recheckAnswer(identity, first, digest, requireAuthority)))) return;
            throw invalid;
        }
        transactions.executeWithoutResult(status -> {
            if (!recheckAnswer(identity, first, digest, requireAuthority)) return;
            var nonResult = completion.save(
                    first.job(), first.assignment(), digest, checked.end(), first.copy(), checked.inputs());
            requireAuthority.run();
            // PostgreSQL rewrites the JSON value when a key changes. Set the progress marker once.
            if (nonResult == null && first.job().progressed()) return;
            if (jobs.recordAnswer(
                            identity.jobId(),
                            identity.workspaceId(),
                            identity.runId(),
                            identity.attempt(),
                            first.job().getEvidenceCopyId(),
                            nonResult)
                    != 1) throw new StaleAttemptException();
        });
    }

    private @Nullable OpenAnswer openAnswer(
            AdmissionIdentity identity, ReviewJob job, String practice, String digest, Runnable requireAuthority) {
        var current = holdAnswer(identity);
        requireAuthority.run();
        // The attempt goes on to its seal, which records that it kept nothing of an ended version.
        if (current.ended()) return null;
        requireSameCopy(job, current.job());
        if (current.job().isAdmitted()
                || !current.job().isCaptured()
                || !receipts.vouchesForLiveAttempt(identity)
                || receipts.writerRefusesAiHeld(job.getId(), job.getWorkspaceId(), job.getAttempt()))
            throw new StaleAttemptException();
        var assignment = assignments.admissible(job).stream()
                .filter(value -> value.practiceSlug().equals(practice))
                .findFirst()
                .orElseThrow(() -> new JobDeliveryException("Choose a practice assigned to this attempt."));
        if (completion.alreadySaved(job, assignment, digest)) return null;
        var copy = receipts.completeReceipt(identity).orElseThrow(StaleAttemptException::new);
        if (!receipts.holdVouchingReceipt(identity, copy)) throw new StaleAttemptException();
        return new OpenAnswer(job, assignment, copy);
    }

    private boolean recheckAnswer(
            AdmissionIdentity identity, OpenAnswer first, String digest, Runnable requireAuthority) {
        var current = holdAnswer(identity);
        requireAuthority.run();
        if (current.ended()) return false;
        requireSameCopy(first.job(), current.job());
        if (current.job().isAdmitted()
                || !current.job().isCaptured()
                || !receipts.vouchesForLiveAttempt(identity)
                || receipts.writerRefusesAiHeld(identity.jobId(), identity.workspaceId(), identity.attempt()))
            throw new StaleAttemptException();
        var assignment = assignments.admissible(first.job()).stream()
                .filter(first.assignment()::equals)
                .findFirst()
                .orElseThrow(StaleAttemptException::new);
        if (completion.alreadySaved(first.job(), assignment, digest)) return false;
        if (receipts.completeReceipt(identity).filter(first.copy()::equals).isEmpty()
                || !receipts.holdVouchingReceipt(identity, first.copy())) throw new StaleAttemptException();
        return true;
    }

    private record HeldAnswer(ReviewJobRepository.AnswerHold job, boolean ended) {}

    private HeldAnswer holdAnswer(AdmissionIdentity identity) {
        receipts.holdCopyAdmission();
        var call = jobs.findCall(identity.jobId(), identity.workspaceId()).orElseThrow(StaleAttemptException::new);
        boolean ended = writeGuard.holdsEndedVersion(identity.workspaceId(), call.reviewId());
        writeGuard.lock(identity.workspaceId(), call.reviewId());
        var held = jobs.lockRunningAttempt(
                        identity.jobId(), identity.workspaceId(), identity.runId(), identity.attempt())
                .orElseThrow(StaleAttemptException::new);
        results.requireCurrentRun(identity);
        return new HeldAnswer(held, ended);
    }
}
