package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.agentruns.context.AttemptFolderBusyException;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import java.io.Serial;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Admission is fenced by workspace, review, job, server and exact execution attempt. */
@Service
@ConditionalOnServerRole
@Slf4j
@NamedInterface(name = "admission", propagate = false)
public class ResultAdmissionService {
    public static final String INADMISSIBLE_REASON_CODE = "inadmissible_results";
    public static final String INTERRUPTED_AFTER_ADMISSION =
            "The review stopped after its observations were admitted. The recorded observations are kept.";
    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final AdmittedResultQuery proof;
    private final ReviewJobAssignments assignments;
    private final AttemptCopyReceipts receipts;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;
    private final ReviewWriteGuard writeGuard;
    private final ReviewCompletion completion;

    public ResultAdmissionService(
            ReviewJobRepository jobs,
            AdmittedResultQuery proof,
            ReviewJobAssignments assignments,
            AttemptCopyReceipts receipts,
            ObjectMapper mapper,
            PlatformTransactionManager manager,
            ReviewWriteGuard writeGuard,
            ReviewCompletion completion,
            AgentRuns runs) {
        this.jobs = jobs;
        this.runs = runs;
        this.proof = proof;
        this.assignments = assignments;
        this.receipts = receipts;
        this.mapper = mapper;
        this.transactions = new TransactionTemplate(manager);
        this.writeGuard = writeGuard;
        this.completion = completion;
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
            @Nullable String message) {}

    private record OpenAnswer(ReviewJob job, ReviewAssignmentSnapshot assignment, UUID copy) {}

    private record CheckedAnswer(PracticeEnd end, ReviewCompletion.AnswerInputs inputs) {}

    public void saveAnswer(
            AdmissionIdentity identity,
            String practice,
            JsonNode end,
            Runnable requireAuthority,
            BiFunction<ReviewJob, ReviewAssignmentSnapshot, PracticeEnd> check) {
        receipts.ensureAttemptFolder(identity);
        String digest = ProvenanceDigest.sha256Hex(mapper.writeValueAsBytes(end));
        var snapshot = answerSnapshot(identity);
        var first = transactions.execute(status -> openAnswer(identity, snapshot, practice, digest, requireAuthority));
        if (first == null) return;
        CheckedAnswer checked;
        try {
            var files = completion.answerFiles(first.job());
            checked = receipts.readLiveCopy(first.job(), () -> {
                var result = check.apply(first.job(), first.assignment());
                return new CheckedAnswer(result, completion.answerInputs(first.job(), result, files));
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
        requireCurrentRun(identity);
        return new HeldAnswer(held, ended);
    }

    public void finishAnswers(AdmissionIdentity identity, Runnable requireAuthority, Consumer<ReviewJob> complete) {
        withAttemptFolder(identity, open -> {
            var job = open.job();
            requireAuthority.run();
            if (receipts.writerRefusesAiHeld(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                throw new StaleAttemptException();
            var sealed = seal(
                    open, identity, SealResultsRequestDTO.ofServer(job.getReviewId(), job.getId(), job.getAttempt()));
            complete.accept(sealed.job());
            return sealed;
        });
    }

    /**
     * Seals the retained set once. Candidates are read from memberships, never resubmitted by the runner. Mentor answers
     * the seal.
     */
    public ReviewJob seal(AdmissionIdentity identity, SealResultsRequestDTO request) {
        return withAttemptFolder(identity, open -> seal(open, identity, request))
                .job();
    }

    /**
     * Seals an attempt that measured nothing, as {@link #seal} does, with no runtime to answer. The answer would read
     * the attempt's copied evidence, which an attempt that captured nothing does not have.
     *
     * @return whether the seal admitted a result that an earlier attempt saved, whose feedback is then composed; false
     *     when no workflow gave one, as when no practice applies. A repeated seal answers as the first one did, so a retry after a failed
     *     hand-on still composes.
     */
    public boolean sealUnmeasured(AdmissionIdentity identity, SealResultsRequestDTO request) {
        return withAttemptFolder(identity, open -> seal(open, identity, request))
                .hasResults();
    }

    /** @param hasResults whether the review holds a result that a workflow gave */
    private record Sealed(ReviewJob job, boolean hasResults) {}

    /**
     * The locked attempt of a write, whether the submitted version that its review reads has ended, and what a seal
     * holds for its board.
     */
    record Opened(ReviewJob job, boolean ended, FeedbackProducerSelection.BoardHold board) {}

    /**
     * The first step of every transaction that stores results: the copy fence, then a seal's board, then the submitted
     * version, then the attempt. The version is held first, so no read or write of the attempt happens before it is
     * known to stand. The board is held before its version, as an expiry locks them.
     */
    Opened open(AdmissionIdentity identity, boolean seals) {
        receipts.holdCopyAdmission();
        var call = jobs.findCall(identity.jobId(), identity.workspaceId()).orElseThrow(StaleAttemptException::new);
        var board = seals
                ? completion.holdBoard(identity.workspaceId(), call.reviewId())
                : FeedbackProducerSelection.BoardHold.NONE;
        boolean ended = writeGuard.holdsEndedVersion(identity.workspaceId(), call.reviewId());
        return new Opened(ownedJob(identity), ended, board);
    }

    private Sealed seal(Opened open, AdmissionIdentity identity, SealResultsRequestDTO request) {
        String digest = ProvenanceDigest.sha256Hex(mapper.writeValueAsBytes(request));
        ReviewJob owned = open.job();
        requireIdentity(owned, request.reviewId(), request.jobId(), request.attempt());
        // A seal that admitted before the end answers a repeat as it did.
        if (isAdmitted(owned)) {
            if (isContinuation(owned) || !digest.equals(owned.getAdmissionDigest()))
                throw new AdmissionConflictException();
            return new Sealed(owned, completion.holdsAnswer(owned));
        }
        if (open.ended()) {
            receipts.adoptWriters(identity, completion.savedCopies(owned));
            completion.sealEnded(identity, owned, digest, open.board());
            jobs.deleteCapturedWork(identity.workspaceId(), identity.jobId());
            logWithheld(owned);
            return new Sealed(owned, false);
        }
        if (!assignments.open(owned).isEmpty()) throw new AdmissionConflictException();
        if (owned.getCapture() == null) owned.setCapture(mapper.createObjectNode());
        var receipt = completion.receipt(owned);
        // The receipt can admit an applicability result whose evidence belongs to an earlier capture.
        receipts.adoptWriters(identity, completion.savedCopies(owned));
        var retained = completion.copyCapture(owned);
        retained.set("admission", mapper.valueToTree(receipt));
        retained.remove("program");
        var slugs = assignments.load(owned).stream()
                .collect(Collectors.toMap(value -> value.id(), value -> value.practiceSlug()));
        var reasons = new LinkedHashMap<ReviewAssignmentId, String>();
        receipt.withheldItems()
                .forEach(value -> reasons.put(
                        new ReviewAssignmentId(owned.getReviewId(), value.practiceId(), value.itemId()),
                        value.reason()));
        retained.set(
                "withheld",
                mapper.valueToTree(reasons.entrySet().stream()
                        .map(value -> new Withheld(
                                Objects.requireNonNull(slugs.get(value.getKey())),
                                Long.toString(value.getKey().itemId()),
                                value.getValue()))
                        .toList()));
        owned.setCapture(retained);
        owned.setAdmissionDigest(digest);
        owned.setAdmissionAttempt(identity.attempt());
        completion.finishSeal(identity, owned, digest, open.board());
        // The results are final, and what composition reads is stored above, in this transaction.
        jobs.deleteCapturedWork(identity.workspaceId(), identity.jobId());
        logWithheld(owned);
        return new Sealed(owned, completion.holdsAnswer(owned));
    }

    /**
     * Logs each practice that a seal ended without an admitted result, by its id and reason code, once the seal
     * commits: a seal that rolls back ended nothing. The reason can also be a stop of the runtime, such as its budget.
     * The record holds neither result text, which can quote the reviewed work, nor the slug, which an admin words.
     */
    private void logWithheld(ReviewJob sealed) {
        JsonNode withheld = Objects.requireNonNull(sealed.getCapture()).path("withheld");
        if (withheld.isEmpty()) return;
        var practices = assignments.load(sealed).stream()
                .collect(Collectors.toMap(
                        value -> value.practiceSlug(), value -> value.id().practiceId(), (a, b) -> a));
        UUID reviewId = sealed.getReviewId();
        UUID jobId = sealed.getId();
        int attempt = sealed.getAttempt();
        TransactionCallbacks.afterCommit(() -> withheld.forEach(entry -> log.atInfo()
                .addKeyValue("event.name", "practice_review.result.withheld")
                .addKeyValue("review.id", reviewId)
                .addKeyValue("job.id", jobId)
                .addKeyValue("job.attempt", attempt)
                .addKeyValue(
                        "practice.id", practices.get(entry.path("practiceSlug").asString()))
                .addKeyValue("review.withheld.reason", entry.path("reason").asString())
                .log("A practice ended without an admitted result")));
    }

    /**
     * A retry with every practice ended seals without capturing or starting a sandbox. An ended version is sealed at
     * once: its sources are not read, and its practices end with that cause. A practice still open stays open for the
     * next attempt, whose start withholds it if its own sources moved. If that attempt cannot read the reviewed version,
     * it seals what this attempt saved and owes the rest. The review's combined sources would not do: they include the
     * discussion, so one new comment would stop practices whose own sources never changed.
     */
    public boolean sealIfComplete(AdmissionIdentity identity) {
        return withAttemptFolder(identity, open -> {
            var job = open.job();
            if (isAdmitted(job)) return false;
            if (!open.ended() && !assignments.open(job).isEmpty()) return false;
            seal(open, identity, SealResultsRequestDTO.ofServer(job.getReviewId(), job.getId(), job.getAttempt()));
            return true;
        });
    }

    public boolean restartAfterCopyLoss(AdmissionIdentity identity) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            var opened = open(identity, false);
            var job = opened.job();
            if (opened.ended() || isAdmitted(job)) return false;
            job.setCapture(null);
            jobs.saveAndFlush(job);
            return true;
        }));
    }

    public boolean hasSavedResults(ReviewJob job) {
        return completion.hasSavedResults(job);
    }

    /** At the retry limit, preserve completed practices and record why the remaining work stopped. */
    public void finishInterrupted(AdmissionIdentity identity, ReviewStopReason reason) {
        withAttemptFolder(identity, open -> {
            var job = open.job();
            if (isAdmitted(job)) return job;
            if (!open.ended()) completion.failOpen(job, reason);
            var request = SealResultsRequestDTO.ofServer(job.getReviewId(), job.getId(), job.getAttempt());
            return seal(open, identity, request).job();
        });
    }

    /**
     * Opens the attempt in one transaction and runs a seal, which reads the attempt's folder only to keep its
     * composition inputs. When this server lacks the folder, the transaction rolls back, the folder is built with no
     * transaction or lock held, and the seal runs once more. A folder that is gone again is retryable
     * ({@link AttemptFolderBusyException}).
     */
    private <T> T withAttemptFolder(AdmissionIdentity identity, Function<Opened, T> seal) {
        Supplier<T> once =
                () -> Objects.requireNonNull(transactions.execute(status -> seal.apply(open(identity, true))));
        try {
            return once.get();
        } catch (AttemptFolderBusyException missing) {
            receipts.ensureAttemptFolder(identity);
            return once.get();
        }
    }

    /**
     * The job that a run drives and the identity its writes are fenced on, read under the run's current lease. The
     * job's {@code run_id} is its current run, and its attempt is the claim's epoch less one, for either run kind.
     *
     * @throws StaleAttemptException when the run no longer holds its lease or drives no job
     */
    public Composing composing(AgentRunFence fence) {
        var identity = identity(fence);
        var job = Objects.requireNonNull(transactions.execute(status -> ownedJob(identity)));
        var deadline = runs.facts(new AgentRunRef(fence.runId(), fence.workspaceId()))
                .map(AgentRunFacts::deadline)
                .orElse(null);
        return new Composing(job, identity, deadline);
    }

    /**
     * A run's job, and the identity its writes are fenced on.
     *
     * @param deadline when the run ends whatever its lease; null for none
     */
    @NamedInterface(name = "admission", propagate = false)
    public record Composing(
            ReviewJob job,
            AdmissionIdentity identity,
            @Nullable Instant deadline) {}

    public AdmissionIdentity identity(AgentRunFence fence) {
        UUID jobId = jobs.findIdByRun(fence.runId(), fence.workspaceId()).orElseThrow(StaleAttemptException::new);
        return new AdmissionIdentity(jobId, fence.workspaceId(), ReviewRunKind.attempt(fence.epoch()), fence.runId());
    }

    public ReviewJob ownedJob(AdmissionIdentity identity) {
        var retained = jobs.findCall(identity.jobId(), identity.workspaceId()).orElseThrow(StaleAttemptException::new);
        writeGuard.lock(identity.workspaceId(), retained.reviewId());
        var job = jobs.findByIdAndWorkspaceIdForUpdate(identity.jobId(), identity.workspaceId())
                .orElseThrow(StaleAttemptException::new);
        if (!job.isHeldBy(identity.runId(), identity.attempt())) throw new StaleAttemptException();
        requireCurrentRun(identity);
        return job;
    }

    private void requireCurrentRun(AdmissionIdentity identity) {
        // The job row first, then its run, as every writer of both takes them; the lease holds until this commits.
        try {
            runs.requireCurrent(new AgentRunFence(
                    identity.runId(), identity.workspaceId(), ReviewRunKind.epoch(identity.attempt())));
        } catch (StaleRunException lost) {
            throw new StaleAttemptException(lost);
        }
    }

    static void requireIdentity(ReviewJob job, UUID reviewId, UUID jobId, int attempt) {
        if (!job.getReviewId().equals(reviewId) || !job.getId().equals(jobId) || !job.isHeldBy(attempt))
            throw new StaleAttemptException();
    }

    public static boolean isAdmitted(ReviewJob job) {
        return job.getAdmissionAttempt() != null && job.getAdmissionDigest() != null;
    }

    /** Whether the job's seal admitted a result, whose feedback its composition then decides. */
    public boolean admittedResults(ReviewJob job) {
        return isAdmitted(job)
                && !proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), citationAttempt(job))
                        .isEmpty();
    }

    public static int citationAttempt(ReviewJob job) {
        return Objects.requireNonNull(job.getAdmissionAttempt());
    }

    /**
     * Whether the claim that took the admitted job came after the one that admitted it. Ask it of a claimed job: a job
     * that waits keeps the number of its last claim, which can be the one that admitted it.
     */
    public static boolean isContinuation(ReviewJob job) {
        return isAdmitted(job) && citationAttempt(job) != job.getAttempt();
    }

    @NamedInterface(name = "admission", propagate = false)
    public record AdmissionIdentity(UUID jobId, long workspaceId, int attempt, UUID runId) {}

    /** A practice that an attempt's seal or completion withheld, as the job's capture keeps it for the answer. */
    public record Withheld(String practiceSlug, String itemId, String reason) {}

    @NamedInterface(name = "admission", propagate = false)
    public static class StaleAttemptException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public StaleAttemptException() {
            super();
        }

        public StaleAttemptException(Throwable cause) {
            super(cause);
        }
    }

    @NamedInterface(name = "admission", propagate = false)
    public static class PublicHistoryRefusedException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public PublicHistoryRefusedException(String message) {
            super(message);
        }

        public PublicHistoryRefusedException(String message, Throwable cause) {
            super(message, cause);
        }
    }
    /** The job that sealed the review, while it still holds the admission that {@code admissionDigest} names. */
    public Optional<Admission> find(UUID jobId, long workspaceId, UUID reviewId, String admissionDigest) {
        return jobs.findByIdAndWorkspaceId(jobId, workspaceId)
                .filter(job -> job.getReviewId().equals(reviewId))
                // The same test as the admitted attempt's: a digest without an attempt is not admitted.
                .filter(ResultAdmissionService::isAdmitted)
                .filter(job -> admissionDigest.equals(job.getAdmissionDigest()))
                .map(job -> new Admission(
                        job.getId(),
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        job.getRunId(),
                        ResultAdmissionService.citationAttempt(job),
                        job.getInput(),
                        composerModel(job)));
    }

    /** The slug of each practice that the job reviewed, by practice id. */
    public Map<Long, String> practiceSlugs(Admission sealed) {
        var slugs = new HashMap<Long, String>();
        assignments
                .load(sealed.workspaceId(), sealed.reviewId(), sealed.input())
                .forEach(
                        assignment -> slugs.putIfAbsent(assignment.practice().practiceId(), assignment.practiceSlug()));
        return slugs;
    }

    /** The attempt whose results the job admitted, while the job still holds the seal's admission. */
    public Optional<Integer> admittedAttempt(UUID jobId, long workspaceId, UUID reviewId, String admissionDigest) {
        return jobs.admittedAttempt(jobId, workspaceId, reviewId, admissionDigest);
    }

    /**
     * Whether somebody who wrote what the review's sealed captures hold refuses AI now
     * ({@link AttemptCopyReceipts#writerRefusesAi}). It is asked before each call to a model that reads the results.
     */
    public boolean writerRefusesAi(long workspaceId, UUID reviewId) {
        return jobs.findAdmitted(reviewId, workspaceId).stream()
                .anyMatch(job -> receipts.writerRefusesAi(
                        job.id(), workspaceId, Objects.requireNonNull(job.admissionAttempt())));
    }

    /** The current database time, including time spent waiting for a row lock in the caller's transaction. */
    public Instant databaseClock() {
        return jobs.databaseClock();
    }

    /** The model that the job froze at admission, which the composer runs on ({@code ConfigSnapshot#model()}). */
    public static @Nullable String composerModel(ReviewJob job) {
        var snapshot = ReviewJob.feedbackConfig(job.getConfigSnapshot());
        if (snapshot == null) return null;
        var model = snapshot.path("model").path("upstreamModelId");
        return model.isString() && !model.asString().isBlank() ? model.asString() : null;
    }

    /**
     * A sealed job as values.
     *
     * @param citationAttempt the attempt whose capture the admitted results cite
     * @param composerModel the model that the job froze at admission; null when it froze none
     */
    @NamedInterface(name = "admission", propagate = false)
    public record Admission(
            UUID jobId,
            long workspaceId,
            UUID reviewId,
            UUID runId,
            int citationAttempt,
            ReviewJobInput input,
            @Nullable String composerModel) {}
}
