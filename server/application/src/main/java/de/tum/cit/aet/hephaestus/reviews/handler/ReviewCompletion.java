package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.context.AttemptFolderBusyException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.StaleAttemptException;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Results and retained evidence; the caller supplies the locked attempt and rechecks its authority before writing. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class ReviewCompletion {
    private final ReviewJobOutput output;
    private final ReviewItemRepository items;
    private final ResultRepository results;
    private final ReviewAssignmentStore membership;
    private final ReviewJobAssignments assignments;
    private final EvidenceFileReads reads;
    private final AttemptCopyReceipts receipts;
    private final ReviewCompositionBasisRepository bases;
    private final ObjectMapper mapper;
    private final PracticeCatalogInjector catalog;
    private final ReviewJobRepository jobs;
    private final FeedbackProducerSelection producers;
    private final ItemDescriptorRegistry descriptors;
    private final OwnerScope owners;

    boolean alreadySaved(ReviewJob job, ReviewAssignmentSnapshot assignment, String digest) {
        var row = items.lockAssignment(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        assignment.id().practiceId(),
                        assignment.id().itemId())
                .filter(member -> job.getId().equals(member.getJobId()))
                .orElseThrow(StaleAttemptException::new);
        if (row.getState() == ReviewItemState.LISTED) return false;
        var detail = row.getDetail();
        if (detail != null && digest.equals(detail.path("answerDigest").asString())) return true;
        throw new ResponseStatusException(HttpStatus.CONFLICT, "This practice already ended with a different answer.");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable String save(
            ReviewJob job,
            ReviewAssignmentSnapshot assignment,
            String digest,
            AnswerAdmission.PracticeEnd end,
            UUID copy,
            AnswerInputs inputs) {
        String nonResult = null;
        if (end.failedStepId() != null || end.unrecordedFailure() != null) {
            var failure = end.failedStepId() == null
                    ? Objects.requireNonNull(end.unrecordedFailure())
                    : linkFailure(job, assignment, end.failedStepId());
            var reason = stop(job, assignment, failure);
            membership.fail(job.getWorkspaceId(), assignment.id(), job.getId(), ReviewWithholdings.unmeasured(reason));
            nonResult = mapper.writeValueAsString(mapper.createObjectNode()
                    .put("practiceSlug", assignment.practiceSlug())
                    .put("reason", reason.name()));
        } else {
            var receipt = output.save(job, end.results(), inputs.captured());
            var review = assignments.review(job);
            // A withheld practice keeps its reason, and the other practices of the attempt go on.
            if (review.kind() == ReviewKind.ITEM && receipt.withheldItems().isEmpty()) {
                var expires = Instant.now().plus(ReviewCompositionBasis.RETENTION);
                var expiry = review.evidenceExpiresAt();
                if (expiry != null && expiry.isBefore(expires)) expires = expiry;
                var original = inputs.original();
                if (original == null) throw new StaleAttemptException();
                var basis = compositionInputs(job, copy, expires, original, inputs.includesContext());
                var pinned = new LinkedHashMap<String, byte[]>();
                catalog.inject(pinned, List.of(assignment), Map.of());
                CompositionEvidence.add(
                        mapper,
                        basis,
                        original,
                        pinned,
                        assignment.practiceSlug(),
                        end.results(),
                        copy,
                        job.getAttempt(),
                        expires);
                bases.save(basis);
            }
        }
        var row = items.lockAssignment(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        assignment.id().practiceId(),
                        assignment.id().itemId())
                .orElseThrow();
        var detail = row.getDetail() instanceof ObjectNode data ? data.deepCopy() : mapper.createObjectNode();
        row.setDetail(detail.put("answerDigest", digest));
        return nonResult;
    }

    private FailureReason linkFailure(ReviewJob job, ReviewAssignmentSnapshot assignment, UUID stepId) {
        owners.ofWorkspaceJob(job.getWorkspaceId());
        var failure = items.linkFailure(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        assignment.id().practiceId(),
                        assignment.id().itemId(),
                        job.getId(),
                        job.getRunId(),
                        ReviewRunKind.epoch(job.getAttempt()),
                        job.getAttempt(),
                        job.getEvidenceCopyId(),
                        assignment.practiceSlug(),
                        stepId)
                .orElseThrow(() -> new JobDeliveryException("Choose a failed step of this practice."));
        return FailureReason.valueOf(failure);
    }

    private ReviewStopReason stop(ReviewJob job, ReviewAssignmentSnapshot assignment, FailureReason reason) {
        return switch (reason) {
            case NOT_CAPTURED -> ReviewStopReason.READINESS_REFUSED;
            case NO_ACCESS -> {
                var capture = job.getCapture();
                if (capture != null
                        && !capture.path("unreadIssues").isEmpty()
                        && assignment.practice().reads().stream()
                                .anyMatch(read -> descriptors
                                        .require(assignment.item().kind())
                                        .evidence()
                                        .linkedIssueSources()
                                        .contains(read.source()))) yield ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE;
                yield ReviewStopReason.READINESS_REFUSED;
            }
            case MODEL_FAILED -> ReviewStopReason.MODEL_UNAVAILABLE;
            case TIME -> ReviewStopReason.TIMED_OUT;
            case BUDGET -> ReviewStopReason.BUDGET;
            case LIMIT -> ReviewStopReason.EVIDENCE_TOO_LARGE;
            case WORKFLOW_FAILED -> ReviewStopReason.WORKFLOW_FAILED;
            case INTERRUPTED, PROVIDER_AWAY -> throw new JobDeliveryException("Choose a failed step of this practice.");
        };
    }

    record AnswerInputs(
            CapturedTextProbe captured, @Nullable Map<String, byte[]> original, boolean includesContext) {}

    enum AnswerFiles {
        NONE,
        QUOTES,
        CONTEXT_AND_QUOTES
    }

    AnswerFiles answerFiles(ReviewJob job) {
        if (assignments.review(job).kind() != ReviewKind.ITEM) return AnswerFiles.NONE;
        return bases.existsByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId())
                ? AnswerFiles.QUOTES
                : AnswerFiles.CONTEXT_AND_QUOTES;
    }

    AnswerInputs answerInputs(ReviewJob job, AnswerAdmission.PracticeEnd end, AnswerFiles files) {
        if (end.failedStepId() != null || end.unrecordedFailure() != null)
            return new AnswerInputs(CapturedTextProbe.NONE, null, false);
        var captured = output.quoteProbe(job);
        if (files == AnswerFiles.NONE) return new AnswerInputs(captured, null, false);
        var quotes = end.results().stream()
                .flatMap(result -> CompositionEvidence.citations(result).stream())
                .toList();
        if (files == AnswerFiles.QUOTES)
            return new AnswerInputs(
                    captured, reads.quotedCompositionInputs(job, quotes).orElse(null), false);
        return new AnswerInputs(
                captured, reads.originalCompositionInputs(job, quotes).orElse(null), true);
    }

    ObjectNode copyCapture(ReviewJob job) {
        var copy = mapper.createObjectNode();
        if (job.getCapture() instanceof ObjectNode capture) copy.setAll(capture);
        return copy;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public FeedbackProducerSelection.BoardHold holdBoard(long workspaceId, UUID reviewId) {
        return producers.holdBoard(workspaceId, reviewId);
    }

    /**
     * Seals an attempt whose submitted version ended: its open assignments end without a result, nothing of
     * the version is kept, and no producer is handed the review.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void sealEnded(
            AdmissionIdentity identity, ReviewJob job, String digest, FeedbackProducerSelection.BoardHold board) {
        var slugs = assignments.load(job).stream()
                .collect(
                        Collectors.toMap(value -> value.id().practiceId(), value -> value.practiceSlug(), (a, b) -> a));
        var withheld = assignments.withholdEndedVersion(job);
        var choice = producers.observationsOnly(job, board);
        job.setFeedbackProducer(choice.producer());
        job.setFeedbackProducerReason(choice.reason());
        var capture = copyCapture(job);
        capture.set("admission", mapper.valueToTree(new AdmissionReceipt(List.of(), withheld)));
        capture.set(
                "withheld",
                mapper.valueToTree(withheld.stream()
                        .map(item -> new ResultAdmissionService.Withheld(
                                Objects.requireNonNull(slugs.get(item.practiceId())),
                                Long.toString(item.itemId()),
                                item.reason()))
                        .toList()));
        job.setCapture(capture);
        job.setAdmissionDigest(digest);
        job.setAdmissionAttempt(identity.attempt());
        jobs.saveAndFlush(job);
    }

    public boolean hasSavedResults(ReviewJob job) {
        return membership.hasSavedResults(job.getWorkspaceId(), job.getReviewId(), job.getId());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void failOpen(ReviewJob job, ReviewStopReason reason) {
        var capture = copyCapture(job);
        var nonResults = capture.withArray("nonResults").deepCopy();
        for (var assignment : assignments.open(job)) {
            membership.fail(job.getWorkspaceId(), assignment.id(), job.getId(), ReviewWithholdings.unmeasured(reason));
            nonResults
                    .addObject()
                    .put("practiceSlug", assignment.practiceSlug())
                    .put("reason", reason.name());
        }
        job.setCapture(capture.set("nonResults", nonResults));
    }

    public AdmissionReceipt receipt(ReviewJob job) {
        output.applicability(job);
        var ids = results.ofJob(job.getWorkspaceId(), job.getReviewId(), job.getId(), job.getAttempt()).stream()
                .map(row -> row.getId())
                .toList();
        var withheld = members(job)
                .filter(row -> row.getState() == ReviewItemState.WITHHELD)
                .map(row ->
                        new WithheldItem(row.getPracticeId(), row.getItemId(), Objects.requireNonNull(row.getReason())))
                .toList();
        return new AdmissionReceipt(ids, withheld);
    }

    /** The copies whose words the job kept in results or in a trial report. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<UUID> savedCopies(ReviewJob job) {
        return members(job)
                .filter(row -> row.getState() == ReviewItemState.JUDGED || row.getState() == ReviewItemState.TRIED)
                .map(row -> Objects.requireNonNull(
                        row.getEvidenceCopyId(), "A judged or tried review item has no evidence copy."))
                .collect(Collectors.toSet());
    }

    /** Whether the review holds a result that a workflow gave, not only the decision that a practice does not apply. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdsAnswer(ReviewJob job) {
        return members(job)
                .filter(row -> row.getState() == ReviewItemState.JUDGED)
                .anyMatch(row -> Objects.requireNonNull(row.getDetail()).has("answerDigest"));
    }

    private Stream<ReviewItem> members(ReviewJob job) {
        return items
                .findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(
                        job.getWorkspaceId(), job.getReviewId(), job.getId())
                .stream();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void finishSeal(
            AdmissionIdentity identity, ReviewJob job, String digest, FeedbackProducerSelection.BoardHold board) {
        var review = assignments.review(job);
        boolean itemReview = review.kind() == ReviewKind.ITEM;
        // The producer is chosen before the seal keeps any input, so a later unit can keep less for a new producer.
        if (itemReview) {
            var choice = producers.choose(job, review, digest, board);
            job.setFeedbackProducer(choice.producer());
            job.setFeedbackProducerReason(choice.reason());
        } else if (review.kind() == ReviewKind.SCAN) {
            // An operational review composes nothing (ADR 0167 decision 7), so no composition run starts for it. A scan
            // has no review pin: only its job says so.
            job.setFeedbackProducer(FeedbackProducer.OBSERVATIONS);
            job.setFeedbackProducerReason(FeedbackProducerReason.SCAN);
        }
        if (itemReview) retainSealBasis(identity, job, digest, review.evidenceExpiresAt());
        jobs.saveAndFlush(job);
    }

    private void retainSealBasis(
            AdmissionIdentity identity, ReviewJob job, String digest, @Nullable Instant occasionExpiry) {
        var basis = bases.findByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId())
                .orElse(null);
        if (basis == null) {
            retainCompositionInputs(identity, job, occasionExpiry);
            basis = bases.findByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId())
                    .orElse(null);
        }
        if (basis == null) return;
        if (!receipts.vouchesForOriginalCopy(
                basis.getCopyId(), job.getId(), job.getWorkspaceId(), basis.getAdmissionAttempt())) {
            bases.deleteForJob(job.getWorkspaceId(), job.getId());
            return;
        }
        if (!job.isLegacyProducer()) {
            dropHistory(basis);
            var files = new LinkedHashMap<String, byte[]>();
            basis.getPayload()
                    .path("files")
                    .properties()
                    .forEach(entry -> files.put(
                            entry.getKey(),
                            Base64.getDecoder().decode(entry.getValue().asString())));
            basis.setBasisDigest(ReviewCompositionBasis.digest(files));
        }
        basis.setAdmissionDigest(digest);
        bases.save(basis);
    }

    private void retainCompositionInputs(AdmissionIdentity identity, ReviewJob job, @Nullable Instant occasionExpiry) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(ReviewCompositionBasis.RETENTION);
        if (occasionExpiry != null) {
            if (!occasionExpiry.isAfter(now)) return;
            if (occasionExpiry.isBefore(expiresAt)) expiresAt = occasionExpiry;
        }
        var copy = receipts.completeReceipt(identity).orElse(null);
        if (copy == null || !receipts.holdVouchingReceipt(identity, copy)) return;
        var original = (job.isLegacyProducer()
                        ? reads.originalCompositionInputs(job)
                        : reads.publicCompositionInputs(job))
                .orElse(null);
        if (original == null) return;
        bases.save(compositionInputs(job, copy, expiresAt, original, true));
    }

    /**
     * A producer other than LEGACY composes nothing from the staged history of earlier results, so the seal keeps none
     * of it. The entries go by name, before the merge decodes the rest.
     */
    private static void dropHistory(ReviewCompositionBasis basis) {
        if (!(basis.getPayload().path("files") instanceof ObjectNode files)) return;
        files.remove(files.propertyNames().stream()
                .filter(path -> path.startsWith(SandboxLayout.HISTORY_PREFIX))
                .toList());
    }

    private ReviewCompositionBasis compositionInputs(
            ReviewJob job, UUID copy, Instant expiresAt, Map<String, byte[]> original, boolean includesContext) {
        var previous = bases.findByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId());
        if (previous.isPresent()) return previous.orElseThrow();
        if (!includesContext) throw new AttemptFolderBusyException("The retained composition inputs changed");
        var basis = new ReviewCompositionBasis();
        basis.setJobId(job.getId());
        basis.setWorkspaceId(job.getWorkspaceId());
        basis.setAdmissionAttempt(job.getAttempt());
        basis.setAdmissionDigest(null);
        basis.setBasisVersion(ReviewCompositionBasis.VERSION);
        var context = new LinkedHashMap<>(original);
        context.keySet().removeIf(path -> path.startsWith(SandboxLayout.REPO_MOUNT_RELATIVE));
        basis.setBasisDigest(ReviewCompositionBasis.digest(context));
        basis.setCopyId(copy);
        basis.setExpiresAt(expiresAt);
        var payload = mapper.createObjectNode();
        var staged = payload.putObject("files");
        context.forEach((path, bytes) -> staged.put(path, Base64.getEncoder().encodeToString(bytes)));
        basis.setPayload(payload);
        // New inputs of another attempt: what the earlier inputs staged and traced does not carry over.
        basis.setCopies(mapper.createArrayNode());
        basis.setTools(mapper.createArrayNode());
        return basis;
    }
}
