package de.tum.cit.aet.hephaestus.agent.handler;

import de.tum.cit.aet.hephaestus.agent.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.agent.context.AttemptFolderBusyException;
import de.tum.cit.aet.hephaestus.agent.context.PublicFeedbackSnapshot;
import de.tum.cit.aet.hephaestus.agent.context.providers.ReviewHistoryContentSource;
import de.tum.cit.aet.hephaestus.agent.handler.composition.ComposedFeedback;
import de.tum.cit.aet.hephaestus.agent.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.agent.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.PracticeStartRequestDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.PracticeStartResponseDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.PrivateProgressDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.ResultCheckResponseDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.StageResponseDTO;
import de.tum.cit.aet.hephaestus.agent.run.AgentRun;
import de.tum.cit.aet.hephaestus.agent.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agent.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agent.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agent.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agent.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.practices.spi.Currentness;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.practices.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.practices.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWriteGuard;
import java.io.Serial;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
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
public class ResultAdmissionService {
    public static final String INADMISSIBLE_REASON_CODE = "inadmissible_results";
    public static final String INTERRUPTED_AFTER_ADMISSION =
            "The review stopped after its observations were admitted. The recorded observations are kept.";
    /** The capture key of the corrections that checks gave: one entry per practice, with the refusal codes. */
    public static final String CORRECTIONS = "corrections";

    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final AdmittedResultQuery proof;
    private final ReviewJobAssignments assignments;
    private final AdmittedResultProjectionService projection;
    private final AttemptCopyReceipts receipts;
    private final ReviewHistoryContentSource history;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;
    private final FeedbackCompositionService composition;
    private final ReviewWriteGuard writeGuard;
    private final PracticeResultStaging staging;

    public ResultAdmissionService(
            ReviewJobRepository jobs,
            AdmittedResultQuery proof,
            ReviewJobAssignments assignments,
            AdmittedResultProjectionService projection,
            AttemptCopyReceipts receipts,
            ReviewHistoryContentSource history,
            ObjectMapper mapper,
            PlatformTransactionManager manager,
            FeedbackCompositionService composition,
            ReviewWriteGuard writeGuard,
            PracticeResultStaging staging,
            AgentRuns runs) {
        this.jobs = jobs;
        this.runs = runs;
        this.proof = proof;
        this.assignments = assignments;
        this.projection = projection;
        this.receipts = receipts;
        this.history = history;
        this.mapper = mapper;
        this.transactions = new TransactionTemplate(manager);
        this.composition = composition;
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
        if (claimed.getStatus() != ReviewJobStatus.RUNNING
                || claimed.getAttempt() != identity.attempt()
                || !identity.runId().equals(claimed.getRunId())) throw new StaleAttemptException();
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
     * Checks one submitted result as staging would and stores nothing of it. The first check of a practice that finds
     * a refusal that a correction can answer records the refusal's codes on the attempt, under {@link #CORRECTIONS}:
     * the session gets that one correction, and the attempt keeps that it was used. The corrected result is then
     * staged, and admission admits or withholds it as it does any result.
     */
    public ResultCheckResponseDTO check(AdmissionIdentity identity, AdmissionRequestDTO request) {
        receipts.ensureAttemptFolder(identity);
        return Objects.requireNonNull(transactions.execute(status -> {
            var open = open(identity, false);
            var job = open.job();
            requireIdentity(job, request.reviewId(), request.jobId(), request.attempt());
            if (isAdmitted(job) || request.results().size() != 1 || !request.nonResults().isEmpty())
                throw new AdmissionConflictException();
            String slug = request.results().getFirst().practiceSlug();
            // An ended version stores nothing; the seal ends the practice.
            if (open.ended()) return new ResultCheckResponseDTO(slug, false, List.of());
            var refusals = staging.check(job, request);
            if (refusals.isEmpty()) return new ResultCheckResponseDTO(slug, false, List.of());
            var capture = job.getCapture() == null
                    ? mapper.createObjectNode()
                    : (ObjectNode) job.getCapture().deepCopy();
            var corrections = capture.withArray(CORRECTIONS);
            boolean first = corrections.valueStream()
                    .noneMatch(used -> slug.equals(used.path("practiceSlug").asString()));
            if (first) {
                var used = corrections.addObject().put("practiceSlug", slug);
                var reasons = used.putArray("refusals");
                refusals.stream()
                        .map(refused -> refused.reason().wireValue())
                        .distinct()
                        .forEach(reasons::add);
                job.setCapture(capture);
                jobs.saveAndFlush(job);
            }
            return new ResultCheckResponseDTO(
                    slug,
                    first,
                    refusals.stream()
                            .map(refused ->
                                    new ResultCheckResponseDTO.Refusal(refused.reason().wireValue(), refused.message()))
                            .toList());
        }));
    }

    /**
     * Seals the retained set once. Candidates are read from memberships, never resubmitted by the runner. {@code
     * beforeAnswer} runs after the seal, and again once the answer's private read holds its locks, before it reads the
     * developer's earlier results and feedback: a read-only recheck that the waits must not leave stale.
     */
    public AdmissionResponseDTO admit(
            AdmissionIdentity identity, SealResultsRequestDTO request, Runnable beforeAnswer) {
        ReviewJob sealed = withAttemptFolder(identity, open -> seal(open, identity, request))
                .job();
        beforeAnswer.run();
        return answer(sealed, beforeAnswer);
    }

    /**
     * Seals an attempt that measured nothing, as {@link #admit} does, with no runtime to answer. The answer would read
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
    private record Opened(ReviewJob job, boolean ended, FeedbackProducerSelection.TeamHold team) {}

    /**
     * The first step of every transaction that stores results: the copy fence, then a seal's team, then the submitted
     * version, then the attempt. The version is held first, so no read or write of the attempt happens before it is
     * known to stand. A team's members are held before the version, as a removal and a leave lock them.
     */
    private Opened open(AdmissionIdentity identity, boolean seals) {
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
                        .map(value -> new AdmissionResponseDTO.Withheld(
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
        return new Sealed(owned, tookStaged);
    }

    /** A retry with every practice ended seals without capturing or starting a sandbox. */
    public boolean sealIfComplete(AdmissionIdentity identity) {
        return withAttemptFolder(identity, open -> {
            var job = open.job();
            if (isAdmitted(job)) return false;
            // An ended version is sealed at once: its sources are not read, and its practices end with that
            // cause.
            if (!open.ended()) {
                var currentness = staging.currentness(job);
                // A practice that no attempt measured is owed, whatever moved since: it runs again.
                if (currentness != Currentness.CURRENT) {
                    staging.failOpen(job, ReviewStopReason.NOT_RUN);
                } else if (!assignments.open(job).isEmpty()) return false;
            }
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

    public AdmissionResponseDTO admittedResponse(ReviewJob job) {
        return answer(job, () -> {});
    }

    /** {@code beforeRead} runs once the private read holds its copy admission and its job, before it reads. */
    private AdmissionResponseDTO answer(ReviewJob job, Runnable beforeRead) {
        if (!isAdmitted(job)) throw new AdmissionConflictException();
        var admitted = proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), citationAttempt(job));
        var results = projection.results(job, admitted);
        var withheld = new ArrayList<AdmissionResponseDTO.Withheld>();
        JsonNode capture = job.getCapture();
        if (capture != null)
            for (var entry : capture.path("withheld")) {
                withheld.add(new AdmissionResponseDTO.Withheld(
                        entry.path("practiceSlug").asString(),
                        entry.path("itemId").asString(),
                        entry.path("reason").asString()));
            }
        FeedbackCompositionService.Read privateRead = null;
        var progress = PrivateFeedbackProgress.NONE;
        // Only a LEGACY composition reads the developer's private history: another producer composes nothing here.
        if (job.getFeedbackProducer() == FeedbackProducer.LEGACY
                && assignments.review(job).kind() == ReviewKind.ITEM
                && !admitted.isEmpty()) {
            progress = composition.privateProgress(job, admitted);
            var identity = new AdmissionIdentity(job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId());
            privateRead = receipts.indexLateRead(
                    identity,
                    () -> Objects.requireNonNull(transactions.execute(status -> {
                        ownedJob(identity);
                        beforeRead.run();
                        return composition.read(job, admitted);
                    })),
                    read -> new AttemptCopyReceipts.LateCopies(read.copies()));
        }
        return new AdmissionResponseDTO(
                AdmissionResponseDTO.CONTRACT_VERSION,
                job.getReviewId(),
                job.getId(),
                citationAttempt(job),
                Objects.requireNonNull(job.getAdmissionDigest()),
                results,
                withheld,
                privateRead == null ? null : FeedbackCompositionService.page(privateRead),
                privateRead == null ? null : FeedbackCompositionService.conversation(privateRead),
                privateRead == null ? null : FeedbackCompositionService.privateHistory(privateRead),
                assignments.publicReviewed(job),
                new PrivateProgressDTO(
                        progress.decidedResultIds().stream()
                                .sorted(Comparator.comparing(UUID::toString))
                                .toList(),
                        progress.practicePageDeliveries(),
                        progress.conversationDeliveries()));
    }

    public void checkPackage(AdmissionIdentity identity, FeedbackPackage request) {
        applyPackage(identity, request, false);
    }

    public PreparedPackage publishPackage(AdmissionIdentity identity, FeedbackPackage request) {
        return Objects.requireNonNull(applyPackage(identity, request, true));
    }

    /**
     * Checks or publishes a feedback package. Publishing decides each piece's fate against the mirror under the
     * package's locks, so the mirror is synced first, with no transaction, as at practice start: the compose run's
     * server may have evicted it. If the provider cannot be reached, a piece whose sources stay unreadable is withheld
     * as {@code UNCORROBORATED}, which is true.
     */
    private @Nullable PreparedPackage applyPackage(
            AdmissionIdentity identity, FeedbackPackage request, boolean publish) {
        // Refused before any private read: a seal that chose another producer than LEGACY composes nothing.
        if (jobs.findByIdAndWorkspaceId(identity.jobId(), identity.workspaceId())
                .filter(job -> job.getFeedbackProducer() != FeedbackProducer.LEGACY)
                .isPresent()) throw new AdmissionConflictException();
        if (publish) {
            Assert.state(
                    !TransactionSynchronizationManager.isActualTransactionActive(),
                    "A feedback package syncs its sources with no transaction");
            try {
                assignments.syncBasis(identity.workspaceId(), request.basisResultIds());
            } catch (RuntimeException unreachable) {
                log.warn(
                        "Feedback package could not sync its sources: jobId={}, errorType={}",
                        identity.jobId(),
                        unreachable.getClass().getName());
            }
        }
        UUID editTarget = request.editOf();
        if (editTarget != null) {
            var listed = publicFeedbackHistory(identity);
            var own = transactions.execute(status -> {
                var owned = ownedJob(identity);
                return composition.ownCopy(owned, editTarget);
            });
            if (!Boolean.TRUE.equals(own)
                    && listed.history().feedback().stream()
                            .noneMatch(entry -> entry.id().equals(request.editOf())
                                    && !entry.withdrawn()
                                    && !entry.bodyUnavailable())) throw new AdmissionConflictException();
        }
        var context = receipts.indexLateRead(
                identity,
                () -> Objects.requireNonNull(transactions.execute(status -> {
                    var owned = ownedJob(identity);
                    if (!isAdmitted(owned) || assignments.review(owned).kind() != ReviewKind.ITEM)
                        throw new AdmissionConflictException();
                    return composition.readForPreparation(
                            owned,
                            proof.forAttempt(
                                    owned.getWorkspaceId(),
                                    owned.getReviewId(),
                                    owned.getId(),
                                    citationAttempt(owned)));
                })),
                read -> new AttemptCopyReceipts.LateCopies(read.copies()));
        return transactions.execute(status -> {
            ReviewJob job = ownedJob(identity);
            if (!isAdmitted(job) || assignments.review(job).kind() != ReviewKind.ITEM)
                throw new AdmissionConflictException();
            var rows = proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), citationAttempt(job));
            Set<UUID> resultIds = rows.stream().map(row -> row.id()).collect(Collectors.toSet());
            var allowed = new HashSet<>(resultIds);
            context.support().stream().map(row -> row.resultId()).forEach(allowed::add);
            if (!allowed.containsAll(request.basisResultIds())) throw new AdmissionConflictException();
            var anchors = projection.anchors(job, rows);
            if (request.editOf() != null) {
                var repaired = composition.repair(job, request, rows, context, anchors, publish);
                jobs.saveAndFlush(job);
                return repaired;
            }
            if (!publish) {
                composition.check(
                        job,
                        request,
                        rows,
                        context,
                        anchors,
                        request.publicComposition() && assignments.publicReviewed(job));
                return null;
            }
            var response = composition.prepare(
                    job,
                    request,
                    rows,
                    context,
                    anchors,
                    request.publicComposition() && assignments.publicReviewed(job));
            jobs.saveAndFlush(job);
            return response;
        });
    }

    /** A review on the work that an earlier attempt prepared, with the admitted anchor of each of its notes. */
    public record PreparedReview(
            @Nullable String summary,
            List<FeedbackCompositionTrace.Support> summaryBasis,
            List<PreparedNote> notes,
            List<FeedbackCompositionTrace.QuietDecision> withheld) {}

    /** One placed note of a prepared review, at the citation it was composed on. */
    public record PreparedNote(
            String body, List<FeedbackCompositionTrace.Support> basedOn, ComposedFeedback.Anchor anchor) {}

    /**
     * The review on the work that an earlier attempt of the job prepared, for the private feedback composed after it.
     * Each placed note is mapped back to the admitted citation it rests on. Empty when the review prepared none, or
     * when its review on the work only records that it was not composed.
     */
    public Optional<PreparedReview> preparedReview(ReviewJob job) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var stored = composition.preparedReviewOnWork(job).orElse(null);
            if (stored == null) return Optional.<PreparedReview>empty();
            var trace = stored.trace();
            var rows = proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), citationAttempt(job));
            var anchorsAt = new HashMap<FeedbackAnchor, List<ComposedFeedback.Anchor>>();
            projection
                    .anchors(job, rows)
                    .forEach((anchor, location) -> anchorsAt
                            .computeIfAbsent(location, ignored -> new ArrayList<>())
                            .add(anchor));
            var notes = new ArrayList<PreparedNote>();
            for (var note : stored.notes()) {
                var support = support(trace, FeedbackCopyKind.LINE_NOTE, note.position());
                var problems = support.stream()
                        .map(FeedbackCompositionTrace.Support::problemId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet());
                anchorsAt.getOrDefault(note.anchor(), List.of()).stream()
                        .filter(anchor -> problems.contains(anchor.problemId()))
                        .min(Comparator.comparingInt(ComposedFeedback.Anchor::citationIndex))
                        .ifPresent(anchor -> notes.add(new PreparedNote(note.body(), support, anchor)));
            }
            var summaryBasis = support(trace, FeedbackCopyKind.SUMMARY, 0);
            String summary = summaryBasis.isEmpty() ? null : stored.summary();
            var withheld = trace.withheld().stream()
                    .filter(decision -> !decision.reason().equals(FeedbackCompositionTrace.QuietDecision.NOT_COMPOSED))
                    .toList();
            if (summary == null && notes.isEmpty() && withheld.isEmpty()) return Optional.<PreparedReview>empty();
            return Optional.of(new PreparedReview(summary, summaryBasis, notes, withheld));
        }));
    }

    private static List<FeedbackCompositionTrace.Support> support(
            FeedbackCompositionTrace trace, FeedbackCopyKind kind, int position) {
        return trace.copies().stream()
                .filter(copy -> copy.kind() == kind && copy.position() == position)
                .findFirst()
                .map(FeedbackCompositionTrace.CopySupport::basedOn)
                .orElse(List.of());
    }

    public PublicFeedbackSnapshot publicFeedbackHistory(AdmissionIdentity identity) {
        var retained = receipts.indexLateRead(
                identity,
                () -> Objects.requireNonNull(transactions.execute(status -> {
                    receipts.holdCopyAdmission();
                    var job = ownedJob(identity);
                    if (!isAdmitted(job) || assignments.review(job).kind() != ReviewKind.ITEM)
                        throw new PublicHistoryRefusedException("History requires an admitted item review");
                    // The owned attempt and the copy admission stay locked while the history is read, so no erasure
                    // falls between reading a copy and indexing it.
                    return history.publicSameItemFeedback(job, assignments.load(job));
                })),
                read -> new AttemptCopyReceipts.LateCopies(read.copies()));
        return retained.response();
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
        var deadline = runs.find(new AgentRunRef(fence.runId(), fence.workspaceId()))
                .map(AgentRun::getDeadline)
                .orElse(null);
        return new Composing(job, identity, deadline);
    }

    /**
     * A run's job, and the identity its writes are fenced on.
     *
     * @param deadline when the run ends whatever its lease; null for none
     */
    public record Composing(
            ReviewJob job,
            AdmissionIdentity identity,
            @Nullable Instant deadline) {}

    public ReviewJob ownedJob(AdmissionIdentity identity) {
        var retained = jobs.findCall(identity.jobId(), identity.workspaceId()).orElseThrow(StaleAttemptException::new);
        writeGuard.lock(identity.workspaceId(), retained.reviewId());
        var job = jobs.findByIdAndWorkspaceIdForUpdate(identity.jobId(), identity.workspaceId())
                .orElseThrow(StaleAttemptException::new);
        if (job.getStatus() != ReviewJobStatus.RUNNING
                || job.getAttempt() != identity.attempt()
                || !identity.runId().equals(job.getRunId())
                || identity.attempt() < 0) throw new StaleAttemptException();
        // The job row first, then its run, as every writer of both takes them; the lease holds until this commits.
        try {
            runs.requireCurrent(new AgentRunFence(
                    identity.runId(), identity.workspaceId(), ReviewRunKind.epoch(identity.attempt())));
        } catch (StaleRunException lost) {
            throw new StaleAttemptException(lost);
        }
        return job;
    }

    private static void requireIdentity(ReviewJob job, UUID reviewId, UUID jobId, int attempt) {
        if (!job.getReviewId().equals(reviewId) || !job.getId().equals(jobId) || job.getAttempt() != attempt)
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

    /** The private feedback this review's attempts already prepared on its admitted results, per destination. */
    public PrivateFeedbackProgress privateProgress(ReviewJob job) {
        if (!isAdmitted(job) || assignments.review(job).kind() != ReviewKind.ITEM) return PrivateFeedbackProgress.NONE;
        var admitted = proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), citationAttempt(job));
        return admitted.isEmpty() ? PrivateFeedbackProgress.NONE : composition.privateProgress(job, admitted);
    }

    public static int citationAttempt(ReviewJob job) {
        return Objects.requireNonNull(job.getAdmissionAttempt());
    }

    public static boolean isContinuation(ReviewJob job) {
        return isAdmitted(job) && citationAttempt(job) != job.getAttempt();
    }

    public record AdmissionIdentity(UUID jobId, long workspaceId, int attempt, UUID runId) {}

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
