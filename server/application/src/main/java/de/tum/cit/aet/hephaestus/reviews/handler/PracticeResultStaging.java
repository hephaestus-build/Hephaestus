package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeQuestion;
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
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.StageResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewOutputService;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStagingStore;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStagingStore.StagedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Staging and retained evidence; the caller supplies the locked attempt and rechecks its authority before writing. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeResultStaging {
    private final ReviewJobOutput output;
    private final PracticeStagingStore staging;
    private final ReviewAssignmentStore membership;
    private final ReviewJobAssignments assignments;
    private final EvidenceFileReads reads;
    private final AttemptCopyReceipts receipts;
    private final ReviewCompositionBasisRepository bases;
    private final ObjectMapper mapper;
    private final PracticeCatalogInjector catalog;
    private final ReviewJobRepository jobs;
    private final FeedbackProducerSelection producers;
    private final ReviewStepQuery steps;

    @Transactional(propagation = Propagation.MANDATORY)
    public StageResponseDTO stage(
            ReviewJob job, AdmissionIdentity identity, AdmissionRequestDTO request, Runnable recheckAuthority) {
        String digest = digest(request);
        String slug = slug(request);
        var assignment = assignments.load(job).stream()
                .filter(value -> value.practiceSlug().equals(slug))
                .findFirst()
                .orElseThrow(AdmissionConflictException::new);
        requirePinnedQuestions(request, assignment.practice().definition());
        var prior = staging.receipt(job.getWorkspaceId(), job.getReviewId(), job.getId(), assignment.id());
        if (prior.isPresent()) {
            if (!digest.equals(prior.orElseThrow().digest())) throw new AdmissionConflictException();
            return new StageResponseDTO(slug, digest);
        }
        if (ResultAdmissionService.isAdmitted(job)) throw new AdmissionConflictException();
        String stepPath = request.results().isEmpty()
                ? null
                : request.results().getFirst().stepPath();
        if (!request.results().isEmpty()) requireStep(job, assignment.practice(), stepPath);
        output.prepareStage(job, request, (owned, candidates) -> {
                    var original =
                            reads.originalCompositionInputs(identity).orElseThrow(AdmissionConflictException::new);
                    var copy = receipts.completeReceipt(identity).orElseThrow(AdmissionConflictException::new);
                    if (!receipts.holdVouchingReceipt(identity, copy)) throw new StaleAttemptException();
                    var expires = Instant.now().plus(ReviewCompositionBasis.RETENTION);
                    var occasionExpiry = assignments.review(owned).evidenceExpiresAt();
                    if (occasionExpiry != null && occasionExpiry.isBefore(expires)) expires = occasionExpiry;
                    var evidence = StagedEvidence.retain(
                            mapper,
                            mapper.treeToValue(
                                    Objects.requireNonNull(owned.getCapture()).path("manifest"), JobFolderIndex.class),
                            candidates.isEmpty() ? null : candidates.getFirst(),
                            original,
                            copy,
                            expires);
                    if (!candidates.isEmpty()
                            && assignments.review(owned).kind().checksOneItem()) {
                        var pinned = new LinkedHashMap<String, byte[]>();
                        catalog.inject(pinned, List.of(assignment), Map.of());
                        evidence.set(
                                "practice",
                                mapper.readTree(Objects.requireNonNull(
                                                pinned.get(SandboxLayout.PRACTICES_PREFIX + "index.json")))
                                        .get(0));
                        String path = SandboxLayout.PRACTICES_PREFIX + assignment.practiceSlug() + ".md";
                        ((ObjectNode) evidence.path("files"))
                                .put(
                                        path,
                                        Base64.getEncoder().encodeToString(Objects.requireNonNull(pinned.get(path))));
                    }
                    evidence.set("nonResults", mapper.valueToTree(request.nonResults()));
                    // Only a trial keeps the answers to a practice's questions.
                    var questions = request.questions();
                    if (questions != null
                            && !questions.isEmpty()
                            && assignments.review(owned).kind() == ReviewKind.TRIAL)
                        evidence.set(
                                "questions",
                                CredentialForm.withoutValues(mapper.<JsonNode>valueToTree(questions.getFirst())));
                    recheckAuthority.run();
                    staging.stage(
                            owned.getWorkspaceId(),
                            owned.getId(),
                            new StagedPractice(
                                    assignment.id(),
                                    owned.getAttempt(),
                                    digest,
                                    candidates.isEmpty() ? null : candidates.getFirst(),
                                    evidence,
                                    null,
                                    stepPath));
                    storeCompositionInputs(owned, copy, expires, original);
                })
                .record(job);
        return new StageResponseDTO(slug, digest);
    }

    /** A result of a practice that a package checks names the step that gave it. Any other result names none. */
    private void requireStep(ReviewJob job, PinnedPractice practice, @Nullable String stepPath) {
        var run = assignments.review(job).runOf(practice.practiceId());
        boolean named = run.isEmpty()
                ? stepPath == null
                : stepPath != null && steps.checked(job, run.get(), stepPath, practice.practiceVersionId());
        if (!named) throw new AdmissionConflictException();
    }

    /** {@link ReviewOutputService#check}: what a correction of the one submitted result can answer. */
    public List<ReviewOutputService.Refused> check(ReviewJob job, AdmissionRequestDTO request) {
        return output.check(job, request);
    }

    /** What staging answers for a request that it does not store: the practice and the digest of the request. */
    public StageResponseDTO unstored(AdmissionRequestDTO request) {
        return new StageResponseDTO(slug(request), digest(request));
    }

    /** {@link FeedbackProducerSelection#holdTeam}: the team that a seal locks before the submitted version. */
    @Transactional(propagation = Propagation.MANDATORY)
    public FeedbackProducerSelection.TeamHold holdTeam(long workspaceId, UUID reviewId) {
        return producers.holdTeam(workspaceId, reviewId);
    }

    /**
     * Seals an attempt whose submitted version ended: its open and staged assignments end without a result, nothing of
     * the version is kept, and no producer is handed the review.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void sealEnded(
            AdmissionIdentity identity, ReviewJob job, String digest, FeedbackProducerSelection.TeamHold team) {
        var slugs = assignments.load(job).stream()
                .collect(
                        Collectors.toMap(value -> value.id().practiceId(), value -> value.practiceSlug(), (a, b) -> a));
        var withheld = assignments.withholdEndedVersion(job);
        var choice = producers.observationsOnly(job, team);
        job.setFeedbackProducer(choice.producer());
        job.setFeedbackProducerReason(choice.reason());
        var capture = job.getCapture() == null
                ? mapper.createObjectNode()
                : (ObjectNode) job.getCapture().deepCopy();
        capture.set("admission", mapper.valueToTree(new AdmissionReceipt(List.of(), withheld)));
        capture.set(
                "withheld",
                mapper.valueToTree(withheld.stream()
                        .map(item -> new ResultAdmissionService.Withheld(
                                Objects.requireNonNull(slugs.get(item.practiceId())),
                                Long.toString(item.itemId()),
                                item.reason()))
                        .toList()));
        capture.put(ResultAdmissionService.ADMITTED_STAGED, false);
        job.setCapture(capture);
        job.setAdmissionDigest(digest);
        job.setAdmissionAttempt(identity.attempt());
        jobs.saveAndFlush(job);
    }

    public List<StagedPractice> staged(ReviewJob job) {
        return staging.staged(job.getWorkspaceId(), job.getReviewId(), job.getId());
    }

    public int endedPractices(ReviewJob job) {
        return membership
                .endedPractices(job.getWorkspaceId(), job.getReviewId(), job.getId())
                .size();
    }

    public boolean hasStaged(ReviewJob job) {
        return membership.hasStaged(job.getWorkspaceId(), job.getReviewId(), job.getId());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void refuseCopy(ReviewJob job, StagedPractice practice) {
        staging.refuseCopy(job.getWorkspaceId(), job.getId(), job.getAttempt(), practice.assignment());
    }

    /** Ends each open practice. The capture keeps the cause for the review, also when the practice stays owed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void failOpen(ReviewJob job, ReviewStopReason reason) {
        var capture = job.getCapture() == null
                ? mapper.createObjectNode()
                : (ObjectNode) job.getCapture().deepCopy();
        var nonResults = capture.withArray("nonResults");
        for (var assignment : assignments.open(job)) {
            membership.fail(
                    job.getWorkspaceId(),
                    assignment.id(),
                    job.getId(),
                    ReviewWithholdings.unmeasured(reason),
                    "The attempt stopped before this practice could finish.");
            nonResults
                    .addObject()
                    .put("practiceSlug", assignment.practiceSlug())
                    .put("reason", reason.name());
        }
        job.setCapture(capture);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AdmissionReceipt sealResults(ReviewJob job, List<StagedPractice> staged) {
        return output.seal(
                job,
                staged.stream()
                        .map(StagedPractice::candidate)
                        .filter(Objects::nonNull)
                        .toList());
    }

    /** {@link FeedbackProducerSelection#linkTeamResults}: what the seal wrote, linked to the team that reads it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void linkTeamResults(ReviewJob job, AdmissionReceipt receipt, FeedbackProducerSelection.TeamHold team) {
        producers.linkTeamResults(job, receipt, team);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void finishSeal(
            AdmissionIdentity identity,
            ReviewJob job,
            String digest,
            List<StagedPractice> staged,
            FeedbackProducerSelection.TeamHold team) {
        var review = assignments.review(job);
        boolean handsOff = review.kind() == ReviewKind.ITEM;
        // The producer is chosen before the seal keeps any input, so a later unit can keep less for a new producer.
        if (handsOff) {
            var choice = producers.choose(job, review, digest, team);
            job.setFeedbackProducer(choice.producer());
            job.setFeedbackProducerReason(choice.reason());
        } else if (review.kind() == ReviewKind.SCAN) {
            // An operational review composes nothing (ADR 0167 decision 7), so no composition run starts for it. A scan
            // has no review pin: only its job says so.
            job.setFeedbackProducer(FeedbackProducer.OBSERVATIONS);
            job.setFeedbackProducerReason(FeedbackProducerReason.SCAN);
        }
        var taken = staged.stream().filter(value -> value.candidate() != null).toList();
        UUID basisCopy = retainSealBasis(identity, job, digest, taken);
        // The results quote the staged copies, also when the seal keeps no basis.
        receipts.adoptWriters(
                identity,
                Stream.concat(
                                Stream.ofNullable(basisCopy),
                                taken.stream()
                                        .map(value -> UUID.fromString(
                                                value.evidence().path("copyId").asString())))
                        .distinct()
                        .toList());
        jobs.saveAndFlush(job);
        if (handsOff) producers.handOff(job);
    }

    /** The copy whose kept files the seal's basis holds; null when the seal keeps no basis. */
    private @Nullable UUID retainSealBasis(
            AdmissionIdentity identity, ReviewJob job, String digest, List<StagedPractice> taken) {
        var basis = bases.findByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId())
                .orElse(null);
        if (basis == null) {
            retainCompositionInputs(identity, job);
            basis = bases.findByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId())
                    .orElse(null);
        }
        if (basis == null) return null;
        if (!receipts.vouchesForOriginalCopy(
                basis.getCopyId(), job.getId(), job.getWorkspaceId(), basis.getAdmissionAttempt())) {
            bases.deleteForJob(job.getWorkspaceId(), job.getId());
            return null;
        }
        if (!job.isLegacyProducer()) dropHistory(basis);
        StagedEvidence.merge(mapper, basis, taken);
        basis.setAdmissionDigest(digest);
        bases.save(basis);
        return basis.getCopyId();
    }

    private void retainCompositionInputs(AdmissionIdentity identity, ReviewJob job) {
        var review = assignments.review(job);
        // A trial never composes, so it keeps no work text for composition.
        if (review.kind() != ReviewKind.ITEM) return;
        Instant now = Instant.now();
        Instant expiresAt = now.plus(ReviewCompositionBasis.RETENTION);
        var occasionExpiry = review.evidenceExpiresAt();
        if (occasionExpiry != null) {
            if (!occasionExpiry.isAfter(now)) return;
            if (occasionExpiry.isBefore(expiresAt)) expiresAt = occasionExpiry;
        }
        var copy = receipts.completeReceipt(identity).orElse(null);
        if (copy == null || !receipts.holdVouchingReceipt(identity, copy)) return;
        var original = (job.isLegacyProducer()
                        ? reads.originalCompositionInputs(identity)
                        : reads.publicCompositionInputs(identity))
                .orElse(null);
        if (original == null) return;
        storeCompositionInputs(job, copy, expiresAt, original);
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

    private void storeCompositionInputs(ReviewJob job, UUID copy, Instant expiresAt, Map<String, byte[]> original) {
        if (assignments.review(job).kind() != ReviewKind.ITEM) return;
        var basis = bases.findByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId())
                .orElseGet(ReviewCompositionBasis::new);
        if (copy.equals(basis.getCopyId()) && basis.getAdmissionAttempt() == job.getAttempt()) return;
        basis.setJobId(job.getId());
        basis.setWorkspaceId(job.getWorkspaceId());
        basis.setAdmissionAttempt(job.getAttempt());
        basis.setAdmissionDigest(null);
        basis.setBasisVersion(ReviewCompositionBasis.VERSION);
        basis.setBasisDigest(ReviewCompositionBasis.digest(original));
        basis.setCopyId(copy);
        basis.setExpiresAt(expiresAt);
        var payload = mapper.createObjectNode();
        var staged = payload.putObject("files");
        original.forEach((path, bytes) -> staged.put(path, Base64.getEncoder().encodeToString(bytes)));
        basis.setPayload(payload);
        // New inputs of another attempt: what the earlier inputs staged and traced does not carry over.
        basis.setCopies(mapper.createArrayNode());
        basis.setTools(mapper.createArrayNode());
        bases.save(basis);
    }

    private String digest(AdmissionRequestDTO request) {
        return ProvenanceDigest.sha256Hex(mapper.writeValueAsBytes(request));
    }

    /** The one practice that a staging request is about. */
    private static String slug(AdmissionRequestDTO request) {
        if (request.results().size() + request.nonResults().size() != 1) throw new AdmissionConflictException();
        String slug = request.results().isEmpty()
                ? request.nonResults().getFirst().practiceSlug()
                : request.results().getFirst().practiceSlug();
        var questions = request.questions();
        if (questions != null
                && questions.stream()
                        .anyMatch(answers -> !answers.practiceSlug().equals(slug)))
            throw new AdmissionConflictException();
        return slug;
    }

    /**
     * The runtime asks the pinned questions in order and stops at the first answer that is not yes, so the answers
     * name a non-empty prefix of the pinned question keys, each key once. Anything else is no answer to these
     * questions.
     */
    private static void requirePinnedQuestions(AdmissionRequestDTO request, PracticeDefinition definition) {
        var questions = request.questions();
        if (questions == null) return;
        var asked = definition.questions();
        var pinned = asked == null
                ? List.<String>of()
                : asked.stream().map(PracticeQuestion::key).toList();
        for (var answers : questions) {
            var keys = answers.answers().stream().map(QuestionAnswer::key).toList();
            if (keys.isEmpty()
                    || keys.size() > pinned.size()
                    || !pinned.subList(0, keys.size()).equals(keys)) throw new AdmissionConflictException();
        }
    }
}
