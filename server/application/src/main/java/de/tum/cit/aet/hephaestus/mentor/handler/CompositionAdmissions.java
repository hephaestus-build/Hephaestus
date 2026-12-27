package de.tum.cit.aet.hephaestus.mentor.handler;

import static de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.citationAttempt;
import static de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.isAdmitted;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.context.PublicFeedbackSnapshot;
import de.tum.cit.aet.hephaestus.mentor.context.providers.PublicHistoryContentSource;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.PrivateProgressDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.StaleAttemptException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.StageResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;
import tools.jackson.databind.JsonNode;

/**
 * The answer to a seal and the feedback packages of an admitted attempt: the private read, the checks and the
 * publication of composed feedback. {@link ResultAdmissionService} seals, and fences each attempt.
 */
@Component
@ConditionalOnServerRole
@Slf4j
public class CompositionAdmissions {
    private final ResultAdmissionService admission;
    private final AgentRuns runs;
    private final ReviewJobRepository jobs;
    private final TransactionTemplate transactions;
    private final AdmittedResultQuery proof;
    private final ReviewJobAssignments assignments;
    private final AdmittedResultProjectionService projection;
    private final AttemptCopyReceipts receipts;
    private final PublicHistoryReads publicHistory;
    private final FeedbackCompositionService composition;

    public CompositionAdmissions(
            ResultAdmissionService admission,
            AgentRuns runs,
            ReviewJobRepository jobs,
            PlatformTransactionManager manager,
            AdmittedResultQuery proof,
            ReviewJobAssignments assignments,
            AdmittedResultProjectionService projection,
            AttemptCopyReceipts receipts,
            PublicHistoryContentSource history,
            FeedbackCompositionService composition) {
        this.admission = admission;
        this.runs = runs;
        this.jobs = jobs;
        this.transactions = new TransactionTemplate(manager);
        this.proof = proof;
        this.assignments = assignments;
        this.projection = projection;
        this.receipts = receipts;
        this.publicHistory = new PublicHistoryReads(assignments, receipts, history, transactions);
        this.composition = composition;
    }

    /**
     * Internal composition inputs and closing decisions, outside the seal's response contract.
     *
     * @param privateFailure why the private read failed, or null when it did not; the response then has no private part
     */
    public record CompositionAdmission(
            AdmissionResponseDTO response,
            Set<UUID> answeredProblems,
            Map<FeedbackDestination, List<UUID>> nothingNew,
            @Nullable RuntimeException privateFailure) {}

    /** The private read of an answer, or why it failed. */
    private record PrivateRead(
            FeedbackCompositionService.Read read, @Nullable RuntimeException failure) {}

    /** A mixed admission needs a separate private read for each linked person. The key reveals no account. */
    public List<String> privateScopes(ReviewJob job) {
        if (!isAdmitted(job) || !job.isLegacyProducer()) return List.of();
        return List.copyOf(groups(job, rows(job)).keySet());
    }

    private List<AdmittedResultSnapshot> rows(ReviewJob job) {
        return proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), citationAttempt(job));
    }

    private static Map<String, List<AdmittedResultSnapshot>> groups(ReviewJob job, List<AdmittedResultSnapshot> rows) {
        if (rows.stream()
                        .map(row -> row.candidate().developerId())
                        .distinct()
                        .limit(2)
                        .count()
                < 2) return Map.of();
        var people = new LinkedHashMap<Long, List<AdmittedResultSnapshot>>();
        for (var row : rows) {
            var person = row.candidate().developerId();
            if (person != null)
                people.computeIfAbsent(person, ignored -> new ArrayList<>()).add(row);
        }
        var groups = new LinkedHashMap<String, List<AdmittedResultSnapshot>>();
        for (var own : people.values()) {
            var first = own.stream()
                    .map(AdmittedResultSnapshot::id)
                    .min(UUID::compareTo)
                    .orElseThrow();
            var key = ProvenanceDigest.sha256Hex((job.getRunId() + "/" + first).getBytes(StandardCharsets.UTF_8));
            groups.put(key, List.copyOf(own));
        }
        return groups;
    }

    public CompositionAdmission privateAdmission(ReviewJob job, String scope, boolean beforeAnswers) {
        if (!isAdmitted(job) || !job.isLegacyProducer()) throw new AdmissionConflictException();
        var own = groups(job, rows(job)).get(scope);
        if (own == null) throw new AdmissionConflictException();
        Instant cutoff =
                beforeAnswers ? null : firstAdmission(runs.facts(job.run()).orElseThrow(StaleAttemptException::new));
        return answer(job, () -> {}, cutoff, own);
    }

    public CompositionAdmission compositionAdmission(ReviewJob job) {
        var run = runs.facts(job.run()).orElseThrow(StaleAttemptException::new);
        return answer(job, () -> {}, firstAdmission(run));
    }

    /** A server stop applies to the eligible destinations before any composition answer exclusion. */
    public CompositionAdmission beforeAnswers(ReviewJob job) {
        return answer(job, () -> {}, null);
    }

    /** Starts a practice of the attempt. Reviews decides the start; the admission controller reaches it here. */
    public PracticeStartResponseDTO start(AdmissionIdentity identity, PracticeStartRequestDTO request) {
        return admission.start(identity, request);
    }

    /** Stages one completed practice. Reviews verifies and stages it; the admission controller reaches it here. */
    public StageResponseDTO stage(AdmissionIdentity identity, AdmissionRequestDTO request) {
        return admission.stage(identity, request);
    }

    /**
     * Seals the retained set once through {@link ResultAdmissionService#seal}, then answers it. {@code beforeAnswer}
     * runs after the seal, and again once the answer's private read holds its locks, before it reads the
     * developer's earlier results and feedback: a read-only recheck that the waits must not leave stale.
     */
    public AdmissionResponseDTO admit(
            AdmissionIdentity identity, SealResultsRequestDTO request, Runnable beforeAnswer) {
        ReviewJob sealed = admission.seal(identity, request);
        beforeAnswer.run();
        return answer(sealed, beforeAnswer, null).response();
    }

    public AdmissionResponseDTO admittedResponse(ReviewJob job) {
        return answer(job, () -> {}, null).response();
    }

    /** {@code beforeRead} runs once the private read holds its copy admission and its job, before it reads. */
    CompositionAdmission answer(ReviewJob job, Runnable beforeRead, @Nullable Instant firstAdmission) {
        if (!isAdmitted(job)) throw new AdmissionConflictException();
        return answer(job, beforeRead, firstAdmission, rows(job));
    }

    private CompositionAdmission answer(
            ReviewJob job,
            Runnable beforeRead,
            @Nullable Instant firstAdmission,
            List<AdmittedResultSnapshot> admitted) {
        var results = projection.results(job, admitted);
        var answered =
                firstAdmission == null ? Set.<UUID>of() : projection.answeredProblems(job, admitted, firstAdmission);
        var answeredResultIds = admitted.stream()
                .filter(row -> !row.problems().isEmpty()
                        && row.problems().stream().allMatch(problem -> answered.contains(problem.id())))
                .map(AdmittedResultSnapshot::id)
                .collect(Collectors.toUnmodifiableSet());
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
        RuntimeException privateFailure = null;
        var progress = PrivateFeedbackProgress.NONE;
        // Only a LEGACY composition reads the developer's private history: another producer composes nothing here.
        if (job.isLegacyProducer() && assignments.review(job).kind() == ReviewKind.ITEM && !admitted.isEmpty()) {
            progress = composition.privateProgress(job, admitted);
            var identity = new AdmissionIdentity(job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId());
            var late = privateRead(
                    identity,
                    beforeRead,
                    () -> firstAdmission == null
                            ? composition.read(job, admitted)
                            : composition.read(job, admitted, answeredResultIds, firstAdmission));
            privateRead = late.read();
            privateFailure = late.failure();
        }
        var response = new AdmissionResponseDTO(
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
                composition.publicReviewed(job),
                new PrivateProgressDTO(
                        progress.decidedResultIds().stream()
                                .sorted(Comparator.comparing(UUID::toString))
                                .toList(),
                        progress.practicePageDeliveries(),
                        progress.conversationDeliveries()));
        return new CompositionAdmission(
                response,
                answered,
                privateRead == null ? Map.of() : privateRead.context().nothingNew(),
                privateFailure);
    }

    /**
     * The private read of an answer. A read that fails leaves the private destinations unavailable and never stops the
     * review on the work: only a session that needs the read fails with it. The second pass repeats the attempt's own
     * checks without a private word, so an attempt that lost its lease, its authority or its own copy is still refused.
     */
    private PrivateRead privateRead(
            AdmissionIdentity identity, Runnable beforeRead, Supplier<FeedbackCompositionService.Read> read) {
        try {
            return new PrivateRead(lateRead(identity, beforeRead, read), null);
        } catch (RuntimeException failed) {
            var none = lateRead(identity, beforeRead, () -> FeedbackCompositionService.Read.none(null));
            log.warn(
                    "The private read of a composition failed, so only the review on the work continues: jobId={},"
                            + " errorType={}",
                    identity.jobId(),
                    failed.getClass().getName());
            return new PrivateRead(none, failed);
        }
    }

    private FeedbackCompositionService.Read lateRead(
            AdmissionIdentity identity, Runnable beforeRead, Supplier<FeedbackCompositionService.Read> read) {
        return receipts.indexLateRead(
                identity,
                () -> Objects.requireNonNull(transactions.execute(status -> {
                    admission.ownedJob(identity);
                    beforeRead.run();
                    return read.get();
                })),
                result -> new AttemptCopyReceipts.LateCopies(result.copies()));
    }

    public void checkPackage(AdmissionIdentity identity, FeedbackPackage request) {
        applyPackage(identity, request, false);
    }

    public PreparedPackage publishPackage(AdmissionIdentity identity, FeedbackPackage request) {
        return Objects.requireNonNull(applyPackage(identity, request, true));
    }

    /** Select before both reads. No private text check or support window may use another person's result. */
    private static List<AdmittedResultSnapshot> privateRows(
            FeedbackPackage request, List<AdmittedResultSnapshot> rows) {
        var ids = Set.copyOf(request.basisResultIds());
        var people = rows.stream()
                .filter(row -> ids.contains(row.id()))
                .map(row -> row.candidate().developerId())
                .distinct()
                .toList();
        if (people.size() != 1 || people.getFirst() == null || request.publicComposition())
            throw new AdmissionConflictException();
        return rows.stream()
                .filter(row -> Objects.equals(row.candidate().developerId(), people.getFirst()))
                .toList();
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
                .filter(job -> !job.isLegacyProducer())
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
                var owned = admission.ownedJob(identity);
                return composition.ownCopy(owned, editTarget);
            });
            if (!Boolean.TRUE.equals(own)
                    && listed.history().feedback().stream()
                            .noneMatch(entry -> entry.id().equals(request.editOf())
                                    && !entry.withdrawn()
                                    && !entry.bodyUnavailable())) throw new AdmissionConflictException();
        }
        boolean onWork =
                request.composition().stream().anyMatch(piece -> piece.destination() == FeedbackDestination.ON_WORK);
        boolean inPrivate =
                request.composition().stream().anyMatch(piece -> piece.destination() != FeedbackDestination.ON_WORK);
        var read = receipts.indexLateRead(
                identity,
                () -> Objects.requireNonNull(transactions.execute(status -> {
                    var owned = admission.ownedJob(identity);
                    if (!isAdmitted(owned) || assignments.review(owned).kind() != ReviewKind.ITEM)
                        throw new AdmissionConflictException();
                    var cutoff = runs.facts(owned.run())
                            .filter(run -> run.kind() == AgentRunKind.REVIEW_COMPOSE)
                            .map(CompositionAdmissions::firstAdmission)
                            .orElse(null);
                    // A review on the work rests on nothing private, so no private read can stop it.
                    if (!inPrivate) return FeedbackCompositionService.Read.none(cutoff);
                    return composition.readForPreparation(owned, privateRows(request, rows(owned)), cutoff);
                })),
                retained -> new AttemptCopyReceipts.LateCopies(retained.copies()));
        var context = publish
                ? read.withCopiedPeople(publicHistory.people(identity, request, () -> admission.ownedJob(identity)))
                : read;
        return transactions.execute(status -> {
            // The package can need copy receipts after it locks the job, the review and the results.
            receipts.holdCopyAdmission();
            ReviewJob job = admission.ownedJob(identity);
            if (!isAdmitted(job) || assignments.review(job).kind() != ReviewKind.ITEM)
                throw new AdmissionConflictException();
            var rows = inPrivate ? privateRows(request, rows(job)) : rows(job);
            Set<UUID> resultIds = rows.stream().map(row -> row.id()).collect(Collectors.toSet());
            var allowed = new HashSet<>(resultIds);
            context.support().stream().map(row -> row.resultId()).forEach(allowed::add);
            if (!allowed.containsAll(request.basisResultIds())) throw new AdmissionConflictException();
            var admitted = projection.admitted(job, rows, onWork);
            if (request.editOf() != null) {
                return composition.repair(job, request, admitted, context, publish);
            }
            if (!publish) {
                composition.check(
                        job,
                        request,
                        admitted,
                        context,
                        request.publicComposition() && composition.publicReviewed(job));
                return null;
            }
            return composition.prepare(
                    job, request, admitted, context, request.publicComposition() && composition.publicReviewed(job));
        });
    }

    /** A review on the work that an earlier attempt prepared, with the admitted anchor of each of its notes. */
    public record PreparedReview(
            @Nullable UUID id,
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
                    .admitted(job, rows, false)
                    .anchors()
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
            return Optional.of(new PreparedReview(stored.id(), summary, summaryBasis, notes, withheld));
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
        return publicHistory.read(identity, () -> admission.ownedJob(identity)).response();
    }

    /** The private feedback this review's attempts already prepared on its admitted results, per destination. */
    public PrivateFeedbackProgress privateProgress(ReviewJob job, String scope) {
        if (!isAdmitted(job) || !job.isLegacyProducer()) throw new AdmissionConflictException();
        var own = groups(job, rows(job)).get(scope);
        if (own == null) throw new AdmissionConflictException();
        return composition.privateProgress(job, own);
    }

    public PrivateFeedbackProgress privateProgress(ReviewJob job) {
        if (!isAdmitted(job) || assignments.review(job).kind() != ReviewKind.ITEM) return PrivateFeedbackProgress.NONE;
        var admitted = proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), citationAttempt(job));
        return admitted.isEmpty() ? PrivateFeedbackProgress.NONE : composition.privateProgress(job, admitted);
    }

    static Instant firstAdmission(AgentRunFacts run) {
        // A plan's first admission is the composition run's first claim. A lost lease carries that time forward.
        return Objects.requireNonNullElse(run.startedAt(), run.createdAt());
    }

    public void restartCompositionPlan(AdmissionIdentity identity) {
        transactions.executeWithoutResult(status -> {
            var job = admission.ownedJob(identity);
            try {
                runs.restartCompositionPlan(
                        new AgentRunFence(job.getRunId(), job.getWorkspaceId(), ReviewRunKind.epoch(job.getAttempt())));
            } catch (StaleRunException lost) {
                throw new StaleAttemptException(lost);
            }
        });
    }

    /** Records a terminal close whose decisions could not be written. */
    public void markCompositionUnrecorded(AdmissionIdentity identity) {
        transactions.executeWithoutResult(status -> {
            var job = admission.ownedJob(identity);
            job.markCompositionUnrecorded();
            jobs.saveAndFlush(job);
        });
    }
}
