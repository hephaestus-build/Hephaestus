package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.agentruns.context.CapturedSourceFingerprints;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.UncapturableReads;
import de.tum.cit.aet.hephaestus.practices.version.UnofferedItemCapabilities;
import de.tum.cit.aet.hephaestus.reviews.context.AppliesWhenEvaluator;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.context.ItemEvidenceCapture;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CapturedEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanItemVersions;
import de.tum.cit.aet.hephaestus.work.context.CaptureConsentRefusedException;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.AppliesWhenCheck;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessDecision;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReason;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReport;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceFingerprint;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceReadinessCheck;
import de.tum.cit.aet.hephaestus.work.evidence.SourceReadinessReason;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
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
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class DefaultReviewExecutionHandler {
    private final ReviewJobAssignments assignments;
    private final AttemptItems attemptItems;
    private final ItemEvidenceCapture evidenceCapture;
    private final JobEvidenceFiles files;
    private final ReviewAssignmentStore capture;
    private final ItemDescriptorRegistry items;
    private final List<ScanItemVersions> scanVersions;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final AppliesWhenEvaluator applicability;
    private final ClasspathSourceCatalogRegistry sourceCatalog;
    private final AttemptCopies copies;
    private final ResultAdmissionService admission;

    public PreparedJobInputs prepareInputs(ReviewJob job) {
        var review = assignments.review(job);
        var loaded = assignments.load(job);
        var item = loaded.getFirst().item();
        // A job holds the pairs of one item, so its pairs share a level: each a file of a scan, or the item itself.
        var level = loaded.getFirst().practice().level();
        // A retry runs only what is still open. A practice that an earlier attempt of the job withheld keeps that
        // withholding and its reason, and is neither captured nor run again.
        var ended = capture.endedPractices(job.getWorkspaceId(), review.id(), job.getId());
        var assigned = loaded.stream()
                .filter(assignment -> !ended.contains(assignment.practice().practiceId()))
                .toList();
        var source = attemptItems.source(item);
        // An admin stopped these practices while the review waited, so it starts without them.
        var stopped = assignments.stopped(job);
        // The capture boundary rejects the whole batch for one read it cannot capture, so such a practice is
        // withheld here and the others are captured. A practice that its item kind cannot support is withheld
        // the same way.
        var refused = new LinkedHashMap<ReviewAssignmentSnapshot, ReviewCaptureDecision>();
        for (var assignment : assigned) {
            var refusal = stopped.contains(assignment.practice().practiceId())
                    ? withheld(
                            assignment,
                            ReviewWithholdings.PRACTICE_STOPPED,
                            new PracticeStopped(assignment.practiceSlug(), clock.instant()))
                    : refusal(assignment, item, level);
            if (refusal != null) refused.put(assignment, refusal);
        }
        // A practice that did not apply to the work that an earlier attempt captured is not open either: it keeps that
        // decision and its copy until the seal.
        var pinned = assigned.stream()
                .filter(a -> !refused.containsKey(a))
                .filter(a -> !provenAbsent(job, a.practiceSlug()))
                .toList();
        if (pinned.isEmpty()) return withoutCapture(job, review.id(), refused.values());
        var occasion = review.occasion();
        boolean saved = review.kind() == ReviewKind.TRIAL && assignments.savedTrial(job);
        Instant expiresAt = saved ? assignments.checkSavedTrial(job) : review.evidenceExpiresAt();
        boolean hasStaged = assignments.hasStaged(job);
        // A kept result belongs to this copy even when the provider has moved on. The claim has already verified
        // access, and reuse verifies the writers of the copy before it restores their words.
        if (hasStaged) {
            var kept = copies.reuse(job, review, pinned, expiresAt);
            if (kept.isPresent()) return kept(job, review.id(), kept.orElseThrow(), refused.values());
            if (admission.restartAfterCopyLoss(
                    new ResultAdmissionService.AdmissionIdentity(
                            job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId()),
                    true)) {
                job.setCapture(null);
                return prepareInputs(job);
            }
        }

        @Nullable ItemSnapshot snapshot = null;
        if (!saved) {
            var readable = attemptItems.pin(job, source, item, pinned.getFirst().version(), occasion);
            if (readable.isEmpty()) return withoutCapture(job, review.id(), consentWithheld(refused.values(), pinned));
            snapshot = readable.orElseThrow();
        }
        if (!hasStaged) {
            var kept = copies.reuse(job, review, pinned, expiresAt);
            if (kept.isPresent()) return kept(job, review.id(), kept.orElseThrow(), refused.values());
        }
        // Every practice's inputs carry the item's record, so a capture reads its source even when no open practice
        // declares it, as on a retry whose remaining practices read only the code.
        var itemEvidence = items.descriptorFor(item.kind())
                .orElseThrow(() -> new IllegalStateException("The captured item kind has no descriptor"))
                .evidence();
        var recordSource = itemEvidence.recordSource();
        var required = pinned.stream()
                .flatMap(a -> practiceSources(a, level, item, recordSource).stream())
                .collect(Collectors.toCollection(HashSet::new));
        var grantedContext = new LinkedHashMap<ReviewAssignmentId, List<String>>();
        if (level == PracticeLevel.MEMBER) {
            var composers = scanVersions.stream()
                    .filter(v -> v.kinds().contains(item.kind()))
                    .toList();
            if (composers.size() != 1)
                throw new IllegalStateException("The scan item needs exactly one version composer");
            var composer = composers.getFirst();
            for (var assignment : pinned)
                grantedContext.put(
                        assignment.id(),
                        composer.contextPaths(
                                assignment.item(),
                                assignment.version(),
                                assignment.practice().scanContext()));
        }
        Set<String> scanPaths = null;
        if (level == PracticeLevel.MEMBER) {
            scanPaths = new HashSet<>();
            for (var assignment : pinned) {
                var path = assignment.item().path();
                if (path != null) scanPaths.add(path);
                scanPaths.addAll(Objects.requireNonNull(grantedContext.get(assignment.id())));
            }
        }
        var copy = files.beginPersonCapture(job);
        PreparedEvidence evidence;
        SavedTrialInputs.@Nullable Prepared frozen;
        try {
            frozen = saved ? assignments.prepareSavedTrial(job) : null;
            evidence = frozen == null
                    ? evidenceCapture.prepare(
                            Objects.requireNonNull(snapshot),
                            new CaptureRequest(
                                    review.id(),
                                    job.getId(),
                                    job.getAttempt(),
                                    required,
                                    SandboxLayout.SOURCE_CONTRACT_VERSION,
                                    SandboxLayout.PRACTICE_CONTRACT_VERSION,
                                    scanPaths,
                                    required,
                                    occasion))
                    : frozen.evidence();
        } catch (RuntimeException failure) {
            files.abortPersonCapture(job);
            var refusal = ItemCaptureException.consentRefusalIn(failure);
            if (refusal == null) throw failure;
            // A person whose work one source holds has not allowed its capture. That is a decision about the work's
            // readers, so the practices that read that source are withheld for it, and the others are captured again
            // without it. A practice that reads several sources is withheld whole, never reviewed on part of them.
            // A refusal that names no source cannot show which practices it covers, so it withholds none of them.
            if (!(refusal instanceof CaptureConsentRefusedException named)) throw failure;
            var refusedSource = named.source();
            var affected = pinned.stream()
                    .filter(a -> practiceSources(a, level, item, recordSource).contains(refusedSource))
                    .toList();
            // No open practice reads the refused source, so the next pass would refuse it again: fail instead.
            if (affected.isEmpty()) throw failure;
            record(job, review.id(), null, consentWithheld(affected));
            return prepareInputs(job);
        }
        try {
            try {
                var manifest = Objects.requireNonNull(evidence.manifest());
                var now = clock.instant();
                var decisions = pinned.stream()
                        .map(a -> readiness(a, manifest, now, level))
                        .toList();
                var checks = new LinkedHashMap<String, AppliesWhenCheck>();
                for (var assignment : pinned) {
                    if (decisions.stream()
                            .noneMatch(d -> d.practiceSlug().equals(assignment.practiceSlug()) && d.ready())) continue;
                    var check = applicability.evaluate(
                            assignment.practice().definition().appliesWhen(), manifest, evidence.files());
                    if (check != null) checks.put(assignment.practiceSlug(), check);
                }
                var captured = new AutomatedReviewReadinessReport(
                        manifest.contractVersion(),
                        manifest.catalogDigest(),
                        item.kind().value(),
                        manifest.capturedAt(),
                        now,
                        decisions,
                        checks);
                var sourceFingerprints = CapturedSourceFingerprints.of(mapper, evidence);
                var captureDecisions = new ArrayList<>(refused.values());
                for (var decision : decisions) {
                    var assignment = pinned.stream()
                            .filter(a -> a.practiceSlug().equals(decision.practiceSlug()))
                            .findFirst()
                            .orElseThrow();
                    var sources = practiceSources(assignment, level, item, recordSource);
                    captureDecisions.add(new ReviewCaptureDecision(
                            assignment.practice().practiceId(),
                            decision.ready() ? ReviewPracticeStatus.READY : ReviewPracticeStatus.WITHHELD,
                            decision.ready()
                                    ? null
                                    : decision.sourceChecks().stream()
                                                    .anyMatch(check -> check.reasonCodes()
                                                            .contains(SourceReadinessReason.SOURCE_INCOMPLETE))
                                            ? ReviewStopReason.EVIDENCE_NOT_READ.name()
                                            : ReviewStopReason.READINESS_REFUSED.name(),
                            captureFacts(
                                    decision,
                                    checks.get(decision.practiceSlug()),
                                    freshnessFingerprints(sourceFingerprints, sources),
                                    sources.stream()
                                            .filter(itemEvidence.itemSources()::contains)
                                            .map(SourceKind::value)
                                            .sorted()
                                            .toList(),
                                    itemEvidence.ordinaryGaps(),
                                    manifest)));
                }
                var reused = record(job, review.id(), copy, captureDecisions);
                var report = captured.withReused(pinned.stream()
                        .filter(a -> reused.contains(a.practice().practiceId()))
                        .map(ReviewAssignmentSnapshot::practiceSlug)
                        .collect(Collectors.toSet()));
                boolean runs = decisions.stream().anyMatch(report::runs);
                var inputs = new CapturedInputs(
                        runs
                                ? frozen == null
                                        ? source.record(Objects.requireNonNull(snapshot), evidence.files())
                                        : frozen.record()
                                : null,
                        grantedContext.entrySet().stream()
                                .collect(
                                        Collectors.toMap(entry -> entry.getKey().practiceId(), Map.Entry::getValue)),
                        Objects.requireNonNullElse(job.getStartedAt(), now),
                        report,
                        unreadIssues(manifest));
                return copies.publish(job, review, pinned, evidence, inputs, expiresAt);
            } catch (RuntimeException failure) {
                evidence.close();
                throw failure;
            }
        } catch (RuntimeException failure) {
            files.abortPersonCapture(job);
            throw failure;
        }
    }

    private PreparedJobInputs kept(
            ReviewJob job, UUID reviewId, PreparedJobInputs prepared, Collection<ReviewCaptureDecision> refused) {
        try {
            if (!refused.isEmpty()) record(job, reviewId, null, refused);
            return prepared;
        } catch (RuntimeException failure) {
            prepared.close();
            throw failure;
        }
    }

    private static boolean provenAbsent(ReviewJob job, String practiceSlug) {
        var earlier = job.getCapture();
        return earlier != null
                && earlier.path("readiness")
                        .path("applicability")
                        .path(practiceSlug)
                        .path("absent")
                        .asBoolean(false);
    }

    /** Records capture's decisions; {@code copy} names what the ready practices are checked on. */
    private Set<Long> record(
            ReviewJob job, UUID reviewId, @Nullable UUID copy, Collection<ReviewCaptureDecision> decisions) {
        return capture.capture(
                job.getWorkspaceId(), reviewId, job.getId(), job.getAttempt(), copy, List.copyOf(decisions));
    }

    /** The withheld decisions of practices that a person's consent kept capture from reading. */
    private List<ReviewCaptureDecision> consentWithheld(
            Collection<ReviewCaptureDecision> refused, List<ReviewAssignmentSnapshot> practices) {
        return Stream.concat(refused.stream(), consentWithheld(practices).stream())
                .toList();
    }

    private List<ReviewCaptureDecision> consentWithheld(List<ReviewAssignmentSnapshot> practices) {
        return practices.stream()
                .map(assignment -> withheld(
                        assignment,
                        ReviewWithholdings.CONSENT_WITHHELD,
                        new ConsentWithheld(assignment.practiceSlug(), clock.instant())))
                .toList();
    }

    private static @Nullable List<UnreadIssue> unreadIssues(JobFolderIndex manifest) {
        for (var entry : manifest.sources()) {
            if (entry.state() instanceof SourceCaptureState.Available available
                    && available.facts().unreadIssues() != null)
                return available.facts().unreadIssues();
        }
        return null;
    }

    /** The recorded facts of a practice that capture withheld because a contributor has not allowed the review. */
    private record ConsentWithheld(String practiceSlug, Instant decidedAt) {}

    /** The recorded facts of a practice that an admin stopped after the review was asked for. */
    private record PracticeStopped(String practiceSlug, Instant decidedAt) {}

    /** Records the withholdings decided before capture, and returns inputs that start no sandbox. */
    private PreparedJobInputs withoutCapture(ReviewJob job, UUID reviewId, Collection<ReviewCaptureDecision> refused) {
        if (!refused.isEmpty()) record(job, reviewId, null, refused);
        return new PreparedJobInputs(Map.of(), List.of(), List.of(), null, null);
    }

    /**
     * Returns the withheld decision for a practice that cannot be captured for the item, or null when it can.
     *
     * <p>An item practice must declare only review events and an About role that the item's descriptor offers.
     * Authoring checks the same descriptor facts, but a stored version is not revalidated, and a requested review
     * bypasses event selection. The check does not require any declared event to have occurred. A file of a scan is
     * not the practice's own item kind, so neither field applies to it.
     */
    private @Nullable ReviewCaptureDecision refusal(
            ReviewAssignmentSnapshot assignment, ItemRef item, PracticeLevel level) {
        if (level == PracticeLevel.ITEM) {
            var descriptor = items.descriptorFor(item.kind())
                    .orElseThrow(() -> new IllegalStateException("The captured item kind has no descriptor"));
            var unoffered = UnofferedItemCapabilities.of(
                    descriptor, assignment.practice().definition());
            if (unoffered != null)
                return withheld(
                        assignment,
                        ReviewWithholdings.ITEM_CAPABILITY_UNSUPPORTED,
                        new UnofferedCapabilities(
                                assignment.practiceSlug(),
                                clock.instant(),
                                item.kind().value(),
                                unoffered.events(),
                                unoffered.about()));
        }
        var reads = unsupportedReads(assignment, item.kind().value(), level);
        return reads == null ? null : withheld(assignment, ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED, reads);
    }

    private ReviewCaptureDecision withheld(ReviewAssignmentSnapshot assignment, String reason, Record facts) {
        return new ReviewCaptureDecision(
                assignment.practice().practiceId(), ReviewPracticeStatus.WITHHELD, reason, mapper.valueToTree(facts));
    }

    /** Returns why the current catalog cannot capture this practice's pinned reads for the item, or null when it can. */
    private @Nullable UnsupportedReads unsupportedReads(
            ReviewAssignmentSnapshot assignment, String itemKind, PracticeLevel level) {
        var reads = assignment.practice().definition().reads(level);
        var uncapturable = UncapturableReads.of(sourceCatalog, reads, itemKind);
        if (uncapturable == null) return null;
        return new UnsupportedReads(
                assignment.practiceSlug(),
                clock.instant(),
                uncapturable.contract(),
                uncapturable.currentContract(),
                itemKind,
                uncapturable.sources());
    }

    /** The recorded capture facts of a practice withheld before capture. */
    private record UnsupportedReads(
            String practiceSlug,
            Instant decidedAt,
            String sourceContract,
            String currentSourceContract,
            String itemKind,
            List<PracticeReadSource> unsupportedSources) {}

    /** The recorded facts of an item practice withheld before capture for what its item kind does not offer. */
    private record UnofferedCapabilities(
            String practiceSlug,
            Instant decidedAt,
            String itemKind,
            List<ItemEventName> unofferedEvents,
            @Nullable AboutRole unofferedAbout) {}

    /**
     * The sources that a practice depends on: the sources it declares, the sources that decide whether it applies, and
     * the item's record that every practice's inputs carry. Capture reads their union, and a person's refusal of one
     * of them withholds the practice. They also decide whether its result stays current (ADR 0086, update of
     * 2026-11-17), together with the change and the checkout, which every session reads. A source that the practice
     * does not declare can change without ending its result, as a bot's comment does for a practice that does not read
     * the discussion.
     */
    private Set<SourceKind> practiceSources(
            ReviewAssignmentSnapshot assignment, PracticeLevel level, ItemRef item, SourceKind recordSource) {
        var definition = assignment.practice().definition();
        var reads = definition.reads(level);
        var sources = new HashSet<SourceKind>();
        sources.add(recordSource);
        reads.sources().forEach(read -> sources.add(read.source()));
        if (level == PracticeLevel.ITEM && definition.appliesWhen() != null)
            sources.addAll(applicability.sources(item.kind(), Objects.requireNonNull(definition.appliesWhen())));
        return sources;
    }

    private static Map<String, String> freshnessFingerprints(Map<String, String> captured, Set<SourceKind> sources) {
        return captured.entrySet().stream()
                .filter(entry -> SourceFingerprint.contentAddressed(new SourceKind(entry.getKey()))
                        || sources.contains(new SourceKind(entry.getKey())))
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private JsonNode captureFacts(
            AutomatedReviewReadinessDecision decision,
            @Nullable AppliesWhenCheck check,
            Map<String, String> sourceFingerprints,
            List<String> ownSources,
            Map<SourceKind, String> ordinaryGaps,
            JobFolderIndex manifest) {
        ObjectNode facts = mapper.valueToTree(decision);
        if (check != null) facts.set("applicability", mapper.valueToTree(check));
        facts.set(ReviewCaptureDecision.SOURCE_FINGERPRINTS, mapper.valueToTree(sourceFingerprints));
        facts.set(ReviewCaptureDecision.OWN_SOURCES, mapper.valueToTree(ownSources));
        var leftOut = facts.putObject(ReviewCaptureDecision.LEFT_OUT);
        for (var source : manifest.sources())
            // A source of unknown completeness does not say that it lacks something.
            if (source.state() instanceof SourceCaptureState.Available available
                    && (available.completeness() == SourceCompleteness.PARTIAL
                            || !available.limitations().isEmpty()))
                leftOut.set(
                        source.kind().value(),
                        mapper.valueToTree(ReviewCaptureDecision.leftOutCodes(
                                available.limitations(), ordinaryGaps.get(source.kind()))));
        return facts;
    }

    /** Whether every practice of the job ended, with a result or with a reason, so that nothing is left to capture. */
    public boolean endedEveryPractice(ReviewJob job) {
        return assignments.open(job).isEmpty();
    }

    private AutomatedReviewReadinessDecision readiness(
            ReviewAssignmentSnapshot assignment, JobFolderIndex manifest, Instant now, PracticeLevel level) {
        var definition = assignment.practice().definition();
        var reasons = new ArrayList<AutomatedReviewReadinessReason>();
        if (definition.reviewedBy().by() != ReviewedByKind.HEPHAESTUS)
            reasons.add(AutomatedReviewReadinessReason.NO_AUTOMATED_REVIEW);
        var reads = definition.reads(level);
        var checks = reads.sources().stream()
                .map(read -> {
                    var state = manifest.sources().stream()
                            .filter(s -> s.kind().equals(read.source()))
                            .map(s -> s.state())
                            .findFirst()
                            .orElse(null);
                    var missing = new ArrayList<SourceReadinessReason>();
                    if (read.need() != ReadNeed.OPTIONAL) {
                        if (!(state instanceof SourceCaptureState.Available available)) {
                            missing.add(SourceReadinessReason.SOURCE_NOT_AVAILABLE);
                            if (state instanceof SourceCaptureState.Unavailable unavailable) {
                                switch (unavailable.reasonCode()) {
                                    case REPOSITORY_FETCH_FAILED ->
                                        missing.add(SourceReadinessReason.REPOSITORY_FETCH_FAILED);
                                    case REVIEW_VERSION_UNAVAILABLE ->
                                        missing.add(SourceReadinessReason.REVIEW_VERSION_UNAVAILABLE);
                                    default -> {}
                                }
                            }
                        } else if (read.need() == ReadNeed.COMPLETE
                                && !available.readsAsComplete()
                                && CapturedEvidence.entriesCutOff(available))
                            missing.add(SourceReadinessReason.SOURCE_INCOMPLETE);
                    }
                    return new SourceReadinessCheck(
                            read.source(),
                            manifest.contractVersion(),
                            now,
                            manifest.capturedAt(),
                            missing.isEmpty(),
                            missing);
                })
                .toList();
        if (checks.stream().anyMatch(check -> !check.meetsRequirements()))
            reasons.add(AutomatedReviewReadinessReason.DECLARED_EVIDENCE_INSUFFICIENT);
        return new AutomatedReviewReadinessDecision(assignment.practiceSlug(), now, reasons.isEmpty(), reasons, checks);
    }
}
