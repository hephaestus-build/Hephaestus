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
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.ResultCheckResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.StageResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewOutputService;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import java.io.Serial;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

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
    private final PracticeResultStaging staging;

    public ResultAdmissionService(
            ReviewJobRepository jobs,
            AdmittedResultQuery proof,
            ReviewJobAssignments assignments,
            AttemptCopyReceipts receipts,
            ObjectMapper mapper,
            PlatformTransactionManager manager,
            ReviewWriteGuard writeGuard,
            PracticeResultStaging staging,
            AgentRuns runs) {
        this.jobs = jobs;
        this.runs = runs;
        this.proof = proof;
        this.assignments = assignments;
        this.receipts = receipts;
        this.mapper = mapper;
        this.transactions = new TransactionTemplate(manager);
        this.writeGuard = writeGuard;
        this.staging = staging;
    }

    /**
     * Starts one practice if the sources its capture read still hold. The check reads only this server's mirror, so the
     * mirror is synced first, with no transaction: another server may have captured the work. The check reads the
     * item's record and holds no lock; the locked start only checks the claim and records its verdict
     * (docs/contributor/agent-runs.mdx § Locks and slow work). If the provider
     * cannot be reached, the check finds the sources unverifiable and withholds the practice as
     * {@code READINESS_REFUSED}, which is true. That reason is carried, so the item's next readiness edge measures the
     * practice again, also an edge whose occasions do not select it.
     */
    public PracticeStartResponseDTO start(AdmissionIdentity identity, PracticeStartRequestDTO request) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "A practice start syncs its sources with no transaction");
        // A start of an attempt that no longer runs, or that already admitted its results, is refused before the slow
        // work, as the locked check would refuse it.
        // Read with no lock; the locked start repeats these checks.
        var claimed = jobs.findByIdAndWorkspaceId(identity.jobId(), identity.workspaceId())
                .orElseThrow(StaleAttemptException::new);
        if (!claimed.isHeldBy(identity.runId(), identity.attempt())) throw new StaleAttemptException();
        if (isAdmitted(claimed)) throw new AdmissionConflictException();
        try {
            assignments.syncSources(claimed, request.practiceSlug());
        } catch (RuntimeException unreachable) {
            log.warn(
                    "Practice start could not sync its sources: jobId={}, practiceSlug={}, errorType={}",
                    identity.jobId(),
                    request.practiceSlug(),
                    unreachable.getClass().getName());
        }
        var checked = assignments.startCurrentness(claimed, request.practiceSlug());
        return Objects.requireNonNull(transactions.execute(status -> {
            var job = ownedJob(identity);
            if (isAdmitted(job)) throw new AdmissionConflictException();
            return new PracticeStartResponseDTO(
                    request.practiceSlug(), assignments.start(job, request.practiceSlug(), checked));
        }));
    }

    /**
     * Reads one submitted result as staging would, and answers what a correction can repair. It locks no job and stores
     * nothing: the runner limits a practice to one correction, and staging checks the result again.
     */
    public ResultCheckResponseDTO check(AdmissionIdentity identity, AdmissionRequestDTO request) {
        receipts.ensureAttemptFolder(identity);
        return Objects.requireNonNull(transactions.execute(status -> {
            receipts.holdCopyAdmission();
            var job = jobs.findByIdAndWorkspaceId(identity.jobId(), identity.workspaceId())
                    .orElseThrow(StaleAttemptException::new);
            if (!job.isHeldBy(identity.runId(), identity.attempt())) throw new StaleAttemptException();
            requireIdentity(job, request.reviewId(), request.jobId(), request.attempt());
            if (isAdmitted(job)
                    || request.results().size() != 1
                    || !request.nonResults().isEmpty()) throw new AdmissionConflictException();
            // An ended version stores nothing; the seal ends the practice.
            var refusals = writeGuard.holdsEndedVersion(identity.workspaceId(), job.getReviewId())
                    ? List.<ReviewOutputService.Refused>of()
                    : staging.check(job, request);
            return new ResultCheckResponseDTO(
                    request.results().getFirst().practiceSlug(),
                    !refusals.isEmpty(),
                    refusals.stream()
                            .map(refused -> new ResultCheckResponseDTO.Refusal(
                                    refused.reason().wireValue(), refused.message()))
                            .toList());
        }));
    }

    /**
     * Verifies and durably stages one completed practice. A lost acknowledgement can repeat only the same body. Staging
     * always reads the attempt's folder, so this server builds it first, with no transaction or lock held.
     */
    public StageResponseDTO stage(AdmissionIdentity identity, AdmissionRequestDTO request) {
        receipts.ensureAttemptFolder(identity);
        return Objects.requireNonNull(transactions.execute(status -> {
            var open = open(identity, false);
            var job = open.job();
            requireIdentity(job, request.reviewId(), request.jobId(), request.attempt());
            // An ended version stores nothing; the seal ends the practice.
            if (open.ended()) return staging.unstored(request);
            var receipt = staging.stage(job, identity, request, () -> ownedJob(identity));
            jobs.saveAndFlush(job);
            return receipt;
        }));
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
     * @return whether the seal admitted a result that an earlier attempt staged, whose feedback is then composed; false
     *     when it refused every staged copy. A repeated seal answers as the first one did, so a retry after a failed
     *     hand-on still composes.
     */
    public boolean sealUnmeasured(AdmissionIdentity identity, SealResultsRequestDTO request) {
        return withAttemptFolder(identity, open -> seal(open, identity, request))
                .tookStaged();
    }

    /** @param tookStaged whether this seal admitted a result that an earlier attempt staged */
    private record Sealed(ReviewJob job, boolean tookStaged) {}

    /** The capture key that keeps {@link Sealed#tookStaged} of the attempt's seal. */
    static final String ADMITTED_STAGED = "admittedStaged";

    /**
     * The locked attempt of a write, whether the submitted version that its review reads has ended, and what a seal
     * holds for its team.
     */
    record Opened(ReviewJob job, boolean ended, FeedbackProducerSelection.TeamHold team) {}

    /**
     * The first step of every transaction that stores results: the copy fence, then a seal's team, then the submitted
     * version, then the attempt. The version is held first, so no read or write of the attempt happens before it is
     * known to stand. A team's members are held before the version, as a removal and a leave lock them.
     */
    Opened open(AdmissionIdentity identity, boolean seals) {
        receipts.holdCopyAdmission();
        var call = jobs.findCall(identity.jobId(), identity.workspaceId()).orElseThrow(StaleAttemptException::new);
        var team = seals
                ? staging.holdTeam(identity.workspaceId(), call.reviewId())
                : FeedbackProducerSelection.TeamHold.NONE;
        boolean ended = writeGuard.holdsEndedVersion(identity.workspaceId(), call.reviewId());
        return new Opened(ownedJob(identity), ended, team);
    }

    private Sealed seal(Opened open, AdmissionIdentity identity, SealResultsRequestDTO request) {
        String digest = ProvenanceDigest.sha256Hex(mapper.writeValueAsBytes(request));
        ReviewJob owned = open.job();
        requireIdentity(owned, request.reviewId(), request.jobId(), request.attempt());
        // A seal that admitted before the end answers a repeat as it did.
        if (isAdmitted(owned)) {
            if (isContinuation(owned) || !digest.equals(owned.getAdmissionDigest()))
                throw new AdmissionConflictException();
            return new Sealed(
                    owned,
                    Objects.requireNonNull(owned.getCapture())
                            .path(ADMITTED_STAGED)
                            .asBoolean(false));
        }
        if (open.ended()) {
            staging.sealEnded(identity, owned, digest, open.team());
            jobs.deleteCapturedWork(identity.workspaceId(), identity.jobId());
            logWithheld(owned);
            return new Sealed(owned, false);
        }
        if (!assignments.open(owned).isEmpty()) throw new AdmissionConflictException();
        var staged = staging.staged(owned);
        for (var entry : staged) {
            if (entry.candidate() == null) continue;
            var copy = UUID.fromString(entry.evidence().path("copyId").asString());
            if (!receipts.vouchesForOriginalCopy(copy, owned.getId(), owned.getWorkspaceId(), entry.attempt())
                    || !Instant.parse(entry.evidence().path("expiresAt").asString())
                            .isAfter(Instant.now())) staging.refuseCopy(owned, entry);
        }
        staged = staging.staged(owned);
        if (owned.getCapture() == null) owned.setCapture(mapper.createObjectNode());
        ownedJob(identity);
        var receipt = staging.sealResults(owned, staged);
        staging.linkTeamResults(owned, receipt, open.team());
        var retained = (ObjectNode) Objects.requireNonNull(owned.getCapture()).deepCopy();
        retained.set("admission", mapper.valueToTree(receipt));
        var nonResults = new LinkedHashMap<String, JsonNode>();
        retained.path("nonResults")
                .forEach(value -> nonResults.put(value.path("practiceSlug").asString(), value));
        staged.forEach(value -> value.evidence()
                .path("nonResults")
                .forEach(nonResult ->
                        nonResults.put(nonResult.path("practiceSlug").asString(), nonResult)));
        retained.set("nonResults", mapper.valueToTree(nonResults.values()));
        var slugs = assignments.load(owned).stream()
                .collect(Collectors.toMap(value -> value.id(), value -> value.practiceSlug()));
        var reasons = new LinkedHashMap<ReviewAssignmentId, String>();
        staged.stream()
                .filter(value -> value.reason() != null)
                .forEach(value -> reasons.put(value.assignment(), Objects.requireNonNull(value.reason())));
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
        // The receipt also holds the Does-not-apply results that capture recorded, so it cannot say alone whether a
        // staged result was taken. The seal withholds a staged candidate by its practice and item, for example for
        // its processing policy, and admits every other one.
        var withheld = receipt.withheldItems().stream()
                .map(value -> List.of(value.practiceId(), value.itemId()))
                .collect(Collectors.toSet());
        boolean tookStaged = staged.stream().anyMatch(value -> {
            var candidate = value.candidate();
            return candidate != null && !withheld.contains(List.of(candidate.practiceId(), candidate.itemId()));
        });
        // Kept with the seal: the staged copies can expire before a repeated seal, which must answer the same.
        retained.put(ADMITTED_STAGED, tookStaged);
        owned.setCapture(retained);
        owned.setAdmissionDigest(digest);
        owned.setAdmissionAttempt(identity.attempt());
        staging.finishSeal(identity, owned, digest, staged, open.team());
        // The results are final, and what composition reads is stored above, in this transaction.
        jobs.deleteCapturedWork(identity.workspaceId(), identity.jobId());
        logWithheld(owned);
        return new Sealed(owned, tookStaged);
    }

    /**
     * Logs each practice that a seal ended without an admitted result, by its id and reason code, once the seal
     * commits: a seal that rolls back ended nothing. The reason can also be a stop of the runtime, such as its budget.
     * The record holds neither result text, which can quote the reviewed work, nor the slug, which an admin words.
     */
    private void logWithheld(ReviewJob sealed) {
        JsonNode capture = sealed.getCapture();
        if (capture == null || capture.path("withheld").isEmpty()) return;
        JsonNode withheld = capture.path("withheld");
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
     * it seals what this attempt staged and owes the rest. The review's combined sources would not do: they include the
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

    public boolean hasStaged(ReviewJob job) {
        return staging.hasStaged(job);
    }

    public int endedPractices(ReviewJob job) {
        return staging.endedPractices(job);
    }

    /** At the retry limit, preserve completed practices and record why the remaining work stopped. */
    public void finishInterrupted(AdmissionIdentity identity, ReviewStopReason reason) {
        withAttemptFolder(identity, open -> {
            var job = open.job();
            if (isAdmitted(job)) return job;
            if (!open.ended()) staging.failOpen(job, ReviewWithholdings.unmeasured(reason));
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
        UUID jobId = jobs.findIdByRun(fence.runId(), fence.workspaceId()).orElseThrow(StaleAttemptException::new);
        var identity =
                new AdmissionIdentity(jobId, fence.workspaceId(), ReviewRunKind.attempt(fence.epoch()), fence.runId());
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

    public ReviewJob ownedJob(AdmissionIdentity identity) {
        var retained = jobs.findCall(identity.jobId(), identity.workspaceId()).orElseThrow(StaleAttemptException::new);
        writeGuard.lock(identity.workspaceId(), retained.reviewId());
        var job = jobs.findByIdAndWorkspaceIdForUpdate(identity.jobId(), identity.workspaceId())
                .orElseThrow(StaleAttemptException::new);
        if (!job.isHeldBy(identity.runId(), identity.attempt())) throw new StaleAttemptException();
        // The job row first, then its run, as every writer of both takes them; the lease holds until this commits.
        try {
            runs.requireCurrent(new AgentRunFence(
                    identity.runId(), identity.workspaceId(), ReviewRunKind.epoch(identity.attempt())));
        } catch (StaleRunException lost) {
            throw new StaleAttemptException(lost);
        }
        return job;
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

    /** A practice that an attempt's seal or staging withheld, as the job's capture keeps it for the answer. */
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
}
