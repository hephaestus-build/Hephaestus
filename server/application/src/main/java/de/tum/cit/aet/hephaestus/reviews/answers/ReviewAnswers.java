package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ReviewJobOutput;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CapturedEvidence;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier.Authorship;
import de.tum.cit.aet.hephaestus.reviews.spi.CoverageOmission;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.OmissionReason;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceiptStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultExample;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.SearchWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.work.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnServerRole
public class ReviewAnswers {
    private final Map<ItemKind, CitationVerifier> verifiers;
    private final ClasspathSourceCatalogRegistry catalogs;
    private final ObjectMapper mapper;
    private final ResultAdmissionService admission;
    private final ReviewJobAssignments assignments;
    private final EvidenceFileReads files;
    private final Validator validator;
    private final ItemDescriptorRegistry descriptors;

    public ReviewAnswers(
            List<CitationVerifier> verifiers,
            ClasspathSourceCatalogRegistry catalogs,
            ObjectMapper mapper,
            ResultAdmissionService admission,
            ReviewJobAssignments assignments,
            EvidenceFileReads files,
            Validator validator,
            ItemDescriptorRegistry descriptors) {
        var byKind = new HashMap<ItemKind, CitationVerifier>();
        for (var verifier : verifiers)
            for (var kind : verifier.kinds())
                if (byKind.putIfAbsent(kind, verifier) != null)
                    throw new IllegalStateException("Multiple citation verifiers handle " + kind.value());
        this.verifiers = Map.copyOf(byKind);
        this.catalogs = catalogs;
        this.mapper = mapper;
        this.admission = admission;
        this.assignments = assignments;
        this.files = files;
        this.validator = validator;
        this.descriptors = descriptors;
    }

    List<Answer.CheckedEvidence> evidence(AdmissionIdentity identity, Answer.EvidenceRequest request) {
        return admission.readAnswer(identity, job -> {
            var assignment = assigned(assignments.admissible(job), request.practice());
            var captured = new Capture(new ReviewJobOutput.AttemptEvidence(job, files), assignment);
            return request.values().stream()
                    .map(value -> {
                        var reasons = new LinkedHashSet<String>();
                        var citation = captured.locate(value, reasons);
                        return citation == null
                                ? new Answer.CheckedEvidence(null, String.join(" ", reasons))
                                : new Answer.CheckedEvidence(
                                        place(citation, captured.added(citation), captured.writerLabels.get(citation)),
                                        null);
                    })
                    .toList();
        });
    }

    @Nullable
    String check(AdmissionIdentity identity, Answer.Check request) {
        return admission
                .<Verdict>readAnswer(identity, job -> {
                    var assignment = assigned(assignments.admissible(job), request.practice());
                    return assess(
                            new ReviewJobOutput.AttemptEvidence(job, files),
                            assignment,
                            assignments.review(job).kind(),
                            request.result(),
                            null,
                            request.searched());
                })
                .refused();
    }

    public void save(AdmissionIdentity identity, String practice, Answer.End end, Runnable requireAuthority) {
        save(identity, practice, mapper.valueToTree(end), requireAuthority);
    }

    void save(AdmissionIdentity identity, String practice, JsonNode body, Runnable requireAuthority) {
        admission.saveAnswer(identity, practice, body, requireAuthority, (job, assignment) -> {
            try {
                var end = mapper.treeToValue(body, Answer.End.class);
                if (end == null
                        || !validator.validate(end).isEmpty()
                        || (end.failure() == null) == (end.result() == null)
                        || (end.read() == null) != (end.result() == null))
                    return new ResultAdmissionService.PracticeEnd(
                            null,
                            ReviewStopReason.WORKFLOW_FAILED,
                            "Return a valid result with its reads or give one failure.");
                if (end.failure() != null) {
                    var failure = end.failure();
                    return new ResultAdmissionService.PracticeEnd(
                            null,
                            stop(job, assignment, failure.reason()),
                            masked(failure.at() == null ? failure.message() : failure.at() + " " + failure.message()));
                }
                var verdict = assess(
                        new ReviewJobOutput.AttemptEvidence(job, files),
                        assignment,
                        assignments.review(job).kind(),
                        Objects.requireNonNull(end.result()),
                        Objects.requireNonNull(end.read()));
                if (verdict.refused() != null)
                    return new ResultAdmissionService.PracticeEnd(
                            null,
                            verdict.notRead() ? ReviewStopReason.EVIDENCE_NOT_READ : ReviewStopReason.WORKFLOW_FAILED,
                            verdict.refused());
                return new ResultAdmissionService.PracticeEnd(verdict.candidate(), null, null);
            } catch (JacksonException invalid) {
                return new ResultAdmissionService.PracticeEnd(
                        null, ReviewStopReason.WORKFLOW_FAILED, "Return a result with its reads or give one failure.");
            } catch (JobDeliveryException refused) {
                return new ResultAdmissionService.PracticeEnd(
                        null,
                        ReviewStopReason.WORKFLOW_FAILED,
                        Objects.requireNonNullElse(refused.getMessage(), "The workflow returned an invalid answer."));
            }
        });
    }

    void end(AdmissionIdentity identity, Runnable requireAuthority, Consumer<ReviewJob> complete) {
        admission.finishAnswers(identity, requireAuthority, complete);
    }

    private ReviewStopReason stop(ReviewJob job, ReviewAssignmentSnapshot assignment, Answer.FailureReason reason) {
        return switch (reason) {
            case NOT_CAPTURED -> ReviewStopReason.READINESS_REFUSED;
            case NOT_READ -> ReviewStopReason.EVIDENCE_NOT_READ;
            case NO_ACCESS -> {
                var capture = job.getCapture();
                if (capture != null
                        && !capture.path("unreadIssues").isEmpty()
                        && assignment
                                .practice()
                                .definition()
                                .reads(assignment.practice().level())
                                .sources()
                                .stream()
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
        };
    }

    private static ReviewAssignmentSnapshot assigned(List<ReviewAssignmentSnapshot> assignments, String practice) {
        return assignments.stream()
                .filter(value -> value.practiceSlug().equals(practice))
                .findFirst()
                .orElseThrow(() -> refuse("Choose a practice assigned to this review."));
    }

    private static JobDeliveryException refuse(String correction) {
        return new JobDeliveryException(correction);
    }

    record Verdict(
            @Nullable ResultCandidate candidate, @Nullable String refused, boolean notRead) {}

    Verdict assess(
            ReviewEvidence files,
            ReviewAssignmentSnapshot assignment,
            ReviewKind kind,
            Answer.Result result,
            Map<String, Answer.SourceRead> read) {
        var verifier = verifiers.get(assignment.item().kind());
        var search = verifier == null
                ? null
                : verifier.searchSource(assignment.item().kind());
        var tree = search == null ? null : read.get(search.value());
        return assess(files, assignment, kind, result, read, tree == null ? List.of() : tree.patterns());
    }

    private Verdict assess(
            ReviewEvidence files,
            ReviewAssignmentSnapshot assignment,
            ReviewKind kind,
            Answer.Result result,
            @Nullable Map<String, Answer.SourceRead> read,
            List<String> searched) {
        var captured = new Capture(files, assignment);
        var errors = new LinkedHashSet<String>();
        if (result.reason().length() > 10_000) errors.add("Use at most 10,000 characters for the reason.");
        if (result.outcome() == ResultOutcome.MET && result.citations().isEmpty())
            errors.add("Quote evidence that shows why the practice is met.");
        if ((result.outcome() == ResultOutcome.NOT_MET) != !result.findings().isEmpty()
                || (result.outcome() == ResultOutcome.NOT_MET && result.evidence() != null))
            errors.add("Give one or more problems for NOT_MET and give problems only for NOT_MET.");
        if ((result.outcome() == ResultOutcome.COULD_NOT_DETERMINE)
                != !result.questions().isEmpty())
            errors.add("Give an open question and what would settle it only for COULD_NOT_DETERMINE.");
        if (result.example() != null && result.outcome() != ResultOutcome.MET)
            errors.add("Give an example only for MET.");

        boolean claimsAbsence = result.findings().stream().anyMatch(problem -> problem.missing() != null);
        var required = captured.sources.entrySet().stream()
                .filter(entry -> entry.getValue() != ReadNeed.OPTIONAL)
                .map(Map.Entry::getKey)
                .toList();
        var repository = captured.repository;
        boolean needsRepositorySearch = claimsAbsence && repository != null && required.contains(repository);
        if (read == null && needsRepositorySearch && searched.stream().noneMatch(pattern -> !pattern.isBlank()))
            errors.add("Search all of the repository before claiming something is missing.");

        Function<Answer.Evidence, @Nullable EvidenceCitation> locate = value -> captured.locate(value, errors);
        var citations = located(result.citations(), locate);
        var example = result.example();
        var exampleCitation = example == null ? null : locate.apply(example.evidence());
        var problems = new ArrayList<ProblemCandidate>();
        var missing = new ArrayList<String>();
        for (var problem : result.findings()) {
            var witnesses = located(problem.evidence(), locate);
            if (problem.what().length() > 160) errors.add("Use at most 160 characters for what each problem shows.");
            if (problem.why() != null && problem.why().length() > 4_000)
                errors.add("Use at most 4,000 characters for why each problem matters.");
            if (problem.evidence().isEmpty()) errors.add("Quote at least one place for each problem.");
            if (problem.missing() != null && problem.missing().isBlank()) errors.add("Name what is missing.");
            captured.checkProblem(kind, witnesses, errors);
            if (problem.missing() != null) {
                captured.checkAbsence(witnesses, errors);
                missing.add(masked(problem.missing()));
            }
            problems.add(new ProblemCandidate(
                    problems.size(),
                    null,
                    problem.severity(),
                    masked(problem.what()),
                    explanation(assignment, problem.why()),
                    witnesses,
                    new StateBasis(""),
                    null));
        }
        captured.checkAuthor(result, citations, exampleCitation, errors);
        if (!errors.isEmpty()) return new Verdict(null, String.join(" ", errors), false);
        if (read == null) return new Verdict(null, null, false);
        var notRead = captured.unread(result.outcome(), required, read, needsRepositorySearch, searched);
        if (notRead != null) return new Verdict(null, notRead, true);
        var coverage = captured.coverage(read);
        var evidence = new ResultEvidence(
                citations,
                missing.isEmpty()
                        ? null
                        : new SearchWarrant(
                                required,
                                String.join(", ", missing),
                                "Captured material from the required sources",
                                searched.isEmpty() ? null : masked(String.join(", ", searched))),
                result.outcome() == ResultOutcome.DOES_NOT_APPLY
                        ? new InapplicabilityWarrant(required, "The practice applies", masked(result.reason()), null)
                        : null,
                result.questions().stream()
                        .map(question ->
                                new OpenQuestion(masked(question.question()), masked(question.settledBy()), null))
                        .toList());
        String reason = masked(result.reason());
        return new Verdict(
                new ResultCandidate(
                        assignment.id().practiceId(),
                        assignment.practice().practiceVersionId(),
                        assignment.item().itemId(),
                        assignment.version().value(),
                        assignment.developerId(),
                        result.outcome(),
                        summary(reason),
                        reason,
                        evidence,
                        example == null || exampleCitation == null
                                ? null
                                : new ResultExample(exampleCitation, masked(example.note())),
                        coverage,
                        problems),
                null,
                false);
    }

    private static List<EvidenceCitation> located(
            List<Answer.Evidence> evidence, Function<Answer.Evidence, @Nullable EvidenceCitation> locate) {
        var found = new ArrayList<EvidenceCitation>();
        for (var value : evidence) {
            var citation = locate.apply(value);
            if (citation != null) found.add(citation);
        }
        return List.copyOf(found);
    }

    private static Answer.Place place(EvidenceCitation citation, boolean added, @Nullable String writer) {
        return new Answer.Place(
                citation.path(),
                citation.startLine(),
                citation.endLine(),
                citation.quote(),
                citation.sourceKind().value(),
                citation.side() == CitationSide.OLD ? true : null,
                citation.anchor() == null ? writer : citation.anchor().labelAtCapture(),
                added);
    }

    private record Occurrence(EvidenceCitation citation, int offset) {}

    private final class Capture {
        private final ReviewEvidence files;
        private final ReviewAssignmentSnapshot assignment;
        private final Map<SourceKind, ReadNeed> sources;
        private final CapturedEvidence evidence;
        private final @Nullable CitationVerifier verifier;
        private final @Nullable SourceKind repository;
        private final @Nullable SourceKind change;
        private final Map<Answer.Evidence, EvidenceCitation> verified = new HashMap<>();
        private final Map<EvidenceCitation, String> writerLabels = new HashMap<>();

        Capture(ReviewEvidence files, ReviewAssignmentSnapshot assignment) {
            this.files = files;
            this.assignment = assignment;
            var practice = assignment.practice();
            this.sources = practice.definition().reads(practice.level()).sources().stream()
                    .collect(Collectors.toMap(source -> source.source(), source -> source.need()));
            this.evidence = CapturedEvidence.of(files.capture(), mapper);
            var kind = assignment.item().kind();
            this.verifier = verifiers.get(kind);
            this.repository = verifier == null ? null : verifier.searchSource(kind);
            this.change = verifier == null ? null : verifier.changeSource(kind);
        }

        boolean whole(SourceKind source) {
            return evidence.capturedWhole(source) && !evidence.leftPartOut(source);
        }

        @Nullable
        String unread(
                ResultOutcome outcome,
                List<SourceKind> required,
                Map<String, Answer.SourceRead> read,
                boolean needsRepositorySearch,
                List<String> searched) {
            boolean applicability = outcome == ResultOutcome.DOES_NOT_APPLY;
            if (read.entrySet().stream()
                    .anyMatch(entry -> entry.getValue().state() == Answer.Read.LISTED
                            && (change == null || !entry.getKey().equals(change.value()))))
                return "Use the file list only for the change.";
            var opened = sources.keySet().stream()
                    .filter(source -> !source.equals(repository))
                    .filter(source -> {
                        var measurement = read.get(source.value());
                        return measurement != null && (applicability || measurement.state() != Answer.Read.LISTED);
                    })
                    .sorted(Comparator.comparing(SourceKind::value))
                    .toList();
            var needed = new LinkedHashSet<>(opened);
            if (!applicability)
                required.stream().filter(source -> !source.equals(repository)).forEach(needed::add);
            var missing = new ArrayList<String>();
            for (var source : needed) {
                var measurement = read.get(source.value());
                if (measurement == null || !evidence.availableSources().contains(source)) {
                    missing.add(source.value());
                    continue;
                }
                boolean readWhole = switch (measurement.state()) {
                    case WHOLE ->
                        sources.get(source) != ReadNeed.COMPLETE
                                || (!evidence.entriesCutOff(source) && measurement.leftOut() == null);
                    case LISTED -> applicability && !evidence.entriesCutOff(source);
                    case PART -> false;
                };
                if (!readWhole) missing.add(source.value());
            }
            if (needsRepositorySearch
                    && repository != null
                    && (searched.stream().noneMatch(pattern -> !pattern.isBlank())
                            || !evidence.availableSources().contains(repository))) missing.add(repository.value());
            if (!missing.isEmpty()) return "The review did not read all of " + String.join(", ", missing) + ".";
            if (applicability && opened.isEmpty()) return "The review did not read any of the practice's sources.";
            return null;
        }

        HostCoverage coverage(Map<String, Answer.SourceRead> read) {
            var receipts = new ArrayList<ReadReceipt>();
            var omissions = new ArrayList<CoverageOmission>();
            var sourcesRead = new LinkedHashMap<String, JsonNode>();
            for (var source : sources.keySet().stream()
                    .sorted(Comparator.comparing(SourceKind::value))
                    .toList()) {
                var measurement = read.get(source.value());
                if (measurement != null)
                    sourcesRead.put(
                            source.value(),
                            mapper.valueToTree(new Answer.SourceRead(
                                    measurement.state(),
                                    maskedNullable(measurement.leftOut()),
                                    measurement.gaps() == null
                                            ? null
                                            : measurement.gaps().stream()
                                                    .map(ReviewAnswers::masked)
                                                    .toList(),
                                    measurement.patterns().stream()
                                            .map(ReviewAnswers::masked)
                                            .toList())));
                if (measurement == null
                        || measurement.state() != Answer.Read.WHOLE
                        || !whole(source)
                        || measurement.leftOut() != null
                        || (measurement.gaps() != null && !measurement.gaps().isEmpty())) {
                    boolean listed = measurement != null && measurement.state() == Answer.Read.LISTED;
                    boolean truncated = (measurement != null && measurement.state() == Answer.Read.PART)
                            || evidence.leftPartOut(source);
                    var reason = !evidence.availableSources().contains(source)
                            ? OmissionReason.UNAVAILABLE
                            : !listed && truncated ? OmissionReason.TRUNCATED : OmissionReason.SELECTION;
                    var items = new ArrayList<String>();
                    if (measurement != null) {
                        if (measurement.leftOut() != null) items.add(masked(measurement.leftOut()));
                        if (measurement.gaps() != null)
                            measurement.gaps().stream()
                                    .map(ReviewAnswers::masked)
                                    .forEach(items::add);
                    }
                    omissions.add(new CoverageOmission(source.value(), 1, reason, items.isEmpty() ? null : items));
                    continue;
                }
                evidence.files().entrySet().stream()
                        .filter(entry -> entry.getValue().kind().equals(source))
                        .sorted(Map.Entry.comparingByKey())
                        .forEach(entry -> receipts.add(new ReadReceipt(
                                source,
                                entry.getKey(),
                                entry.getKey(),
                                assignment.version().value(),
                                ReadReceiptStatus.COMPLETE,
                                entry.getValue().sha256(),
                                null,
                                null,
                                null,
                                null)));
            }
            return new HostCoverage(
                    omissions.isEmpty(),
                    omissions,
                    receipts.size(),
                    0,
                    0,
                    receipts,
                    null,
                    null,
                    workflowDigests(files.capture(), assignment.practiceSlug()),
                    sourcesRead);
        }

        @Nullable
        EvidenceCitation locate(Answer.Evidence value, Set<String> errors) {
            var prior = verified.get(value);
            if (prior != null) return prior;
            String path = value.path().strip();
            String quote = value.quote().strip();
            if (quote.contains("…")) {
                errors.add("Give two quotes.");
                return null;
            }
            if (Boolean.FALSE.equals(value.removed())) {
                errors.add("Use removed only when quoting a removed line.");
                return null;
            }
            var side = Boolean.TRUE.equals(value.removed()) ? CitationSide.OLD : CitationSide.NEW;
            Map<String, CitableText> texts = new LinkedHashMap<>();
            for (var source : sources.keySet()) {
                var contract = catalogs.current().source(source).orElse(null);
                if (contract == null
                        || !contract.appliesTo(assignment.item().kind().value())
                        || !catalogs.isSourceUsePermitted(source, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)
                        || !evidence.availableSources().contains(source)) continue;
                for (var text : evidence.texts(source)) {
                    if (text.side() != side || !path.equals(text.path())) continue;
                    if (text.commit() == null && contract.citation().commit() == CitationRequirement.REQUIRED) continue;
                    if (text.commit() != null && contract.citation().commit() == CitationRequirement.FORBIDDEN)
                        continue;
                    if (side == CitationSide.OLD
                            && (verifier == null || contract.citation().side() == CitationRequirement.FORBIDDEN))
                        continue;
                    String key = text.source() + "\n" + text.stagedPath();
                    texts.merge(key, text, (first, second) -> first.commit() != null ? first : second);
                }
            }

            var matches = new ArrayList<Occurrence>(2);
            var onLine = new ArrayList<Occurrence>(2);
            var leftOut = new AtomicBoolean();
            var actualLine = new AtomicReference<String>();
            for (var text : texts.values()) {
                var body = files.readText(text.stagedPath(), text.sha256()).orElse(null);
                if (body == null) continue;
                if (value.line() != null && actualLine.get() == null)
                    body.lines().skip(value.line() - 1L).findFirst().ifPresent(line -> {
                        if (!line.contains(LeftOutWords.MARKER)) actualLine.set(summary(CredentialForm.mask(line)));
                    });
                var source = new SourceKind(text.source());
                String witness = sourcePath(source, text);
                if (witness.isEmpty()) continue;
                var contract = catalogs.requireSource(source).citation();
                var citationSide = contract.side() == CitationRequirement.FORBIDDEN ? null : side;
                locations(body, quote, match -> {
                    if (evidence.leftWordsOut(source) && touchesLeftOutWords(body, match.start(), match.end())) {
                        leftOut.set(true);
                        return;
                    }
                    boolean preferred = value.line() != null && value.line().intValue() == match.firstLine();
                    if (matches.size() >= 2 && (!preferred || onLine.size() >= 2)) return;
                    String exact = body.substring(match.start(), match.end());
                    if (!StorableText.isStorable(exact)) return;
                    var citation = new EvidenceCitation(
                            source,
                            witness,
                            path,
                            citationSide,
                            text.commit(),
                            match.firstLine(),
                            match.lastLine(),
                            exact,
                            new CitationProof(
                                    CitationVerificationStatus.VERIFIED,
                                    text.sha256(),
                                    CanonicalDigest.sha256Hex(exact)),
                            null);
                    var occurrence = new Occurrence(citation, match.start());
                    if (matches.size() < 2) matches.add(occurrence);
                    if (preferred && onLine.size() < 2) onLine.add(occurrence);
                });
            }
            var selected = matches.size() > 1 && value.line() != null ? onLine : matches;
            if (selected.size() != 1) {
                errors.add(
                        leftOut.get() && selected.isEmpty()
                                ? "Quote words that are available to review in " + path + "."
                                : matches.size() > 1
                                        ? "Give the line or a longer unique quote in " + path + " at "
                                                + matches.stream()
                                                        .map(this::describeOccurrence)
                                                        .collect(Collectors.joining(" or "))
                                                + "."
                                        : actualLine.get() != null
                                                ? "Quote the captured line \"" + actualLine.get() + "\"."
                                                : "Quote a unique place in a captured source declared by this practice at "
                                                        + path + ".");
                return null;
            }
            var occurrence = selected.getFirst();
            var citation = occurrence.citation();
            if (verifier != null) {
                var domain = verifier.verify(domainCheck(List.of(citation)));
                if (!domain.refusals().isEmpty()) {
                    domain.refusals()
                            .forEach(refusal -> errors.add(
                                    refusal.reason() == CandidateRefusal.CITATION_ELEMENT_UNRESOLVED
                                            ? "Give two quotes."
                                            : "Choose another place for this quote (" + refusal.message() + ")."));
                    return null;
                }
                if (side == CitationSide.OLD && !verifier.hasChangedLine(domainCheck(List.of(citation)))) {
                    errors.add("Mark a quote as removed only when it includes a line removed by this change.");
                    return null;
                }
                var anchor = domain.anchors().get(0);
                if (anchor != null) citation = citation.withAnchor(anchor);
            }
            String writer = writerLabel(occurrence);
            if (writer != null) writerLabels.put(citation, writer);
            verified.put(value, citation);
            return citation;
        }

        private String describeOccurrence(Occurrence occurrence) {
            String line = Integer.toString(occurrence.citation().startLine());
            String writer = writerLabel(occurrence);
            return writer == null ? line : line + " (" + writer + ")";
        }

        private @Nullable String writerLabel(Occurrence occurrence) {
            if (verifier == null) return null;
            var writer = verifier.writerLabel(occurrence.citation(), occurrence.offset(), this::readRecord);
            return writer == null ? null : summary(masked(writer));
        }

        boolean added(EvidenceCitation citation) {
            return citation.side() != CitationSide.OLD
                    && verifier != null
                    && verifier.hasChangedLine(domainCheck(List.of(citation)));
        }

        private String sourcePath(SourceKind source, CitableText text) {
            String path = text.path();
            String record = text.stagedPath().startsWith("context/citable-records/") && path.contains("#/")
                    ? path.substring(0, path.indexOf("#/"))
                    : path;
            for (String own : List.of(record, text.stagedPath())) {
                var proof = evidence.files().get(own);
                if (proof != null && proof.kind().equals(source)) return own;
            }
            return evidence.files().entrySet().stream()
                    .filter(entry -> entry.getValue().kind().equals(source))
                    .map(Map.Entry::getKey)
                    .sorted()
                    .findFirst()
                    .orElse("");
        }

        private CitationCheck domainCheck(List<EvidenceCitation> citations) {
            var checked = new ArrayList<CitationToCheck>();
            for (var citation : citations) {
                checked.add(new CitationToCheck(
                        checked.size(),
                        citation.sourceKind().value(),
                        citation.path(),
                        Objects.requireNonNullElse(citation.side(), CitationSide.NEW),
                        citation.commit(),
                        citation.startLine(),
                        citation.endLine(),
                        citation.quote()));
            }
            var version = assignment.version();
            return new CitationCheck(
                    files.workspaceId(),
                    assignment.item(),
                    version,
                    version.baseVersion() == null ? null : new ItemVersion(version.baseVersion(), null),
                    files.verificationDirectory(),
                    checked,
                    List.of());
        }

        void checkAbsence(List<EvidenceCitation> citations, Set<String> errors) {
            if (citations.stream()
                    .map(EvidenceCitation::sourceKind)
                    .anyMatch(source -> evidence.entriesCutOff(source) || evidence.isPartOfPage(source)))
                errors.add(
                        "Only a part of this was captured, so nothing can be called missing. If it decides, answer COULD_NOT_DETERMINE and ask for it.");
        }

        void checkProblem(ReviewKind kind, List<EvidenceCitation> citations, Set<String> errors) {
            String path = assignment.item().path();
            if (kind == ReviewKind.SCAN
                    && path != null
                    && citations.stream().noneMatch(citation -> path.equals(citation.path())))
                errors.add("Quote the file this scan reviews.");
            if (verifier != null) {
                var check = domainCheck(citations);
                if (verifier.requiresChangeWitness(check) && !verifier.hasChangedWork(check))
                    errors.add("If the change did not cause it, leave it out.");
            }
            checkAuthor(citations, errors);
        }

        void checkAuthor(
                Answer.Result result,
                List<EvidenceCitation> citations,
                @Nullable EvidenceCitation example,
                Set<String> errors) {
            if (result.outcome() == ResultOutcome.MET) checkAuthor(citations, errors);
            if (example != null) checkAuthor(List.of(example), errors);
        }

        void checkAuthor(List<EvidenceCitation> citations, Set<String> errors) {
            var kind = assignment.item().kind();
            if (!descriptors
                    .descriptorFor(kind)
                    .map(ItemDescriptor::requiresAuthoredEvidence)
                    .orElse(false)) return;
            if (verifier == null) {
                errors.add("Put a quote by the person under review first.");
                return;
            }
            Long person = assignment.developerId();
            if (person == null
                    || citations.isEmpty()
                    || verifier.authorship(kind, citations.getFirst(), person.longValue(), this::readRecord)
                            != Authorship.BY_PERSON) errors.add(verifier.authorCorrection());
        }

        private @Nullable String readRecord(String record) {
            var proof = evidence.files().get(record);
            return proof == null ? null : files.readText(record, proof.sha256()).orElse(null);
        }
    }

    private @Nullable Map<String, String> workflowDigests(@Nullable JsonNode capture, String practice) {
        var program = ReviewInputFiles.fromCapture(mapper, capture);
        if (program == null) return null;
        for (var entry : program.path("practices")) {
            if (!practice.equals(entry.path("key").asString())) continue;
            var workflows = program.path("workflows");
            return Map.of(
                    "review",
                    program.path("review").path("digest").asString(),
                    "default",
                    workflows.path("default").path("digest").asString(),
                    "practice",
                    workflows
                            .path(entry.path("workflow").asString())
                            .path("digest")
                            .asString());
        }
        return null;
    }

    private record Match(int start, int end, int firstLine, int lastLine) {}

    private static final class Folded {
        final String text;
        final int[] starts;
        final int[] ends;

        Folded(String text, int[] starts, int[] ends) {
            this.text = text;
            this.starts = starts;
            this.ends = ends;
        }
    }

    private static final Pattern MARKS = Pattern.compile("(?m)^[+\\- ]?\\d+\\| ?");
    private static final Pattern ENTITY = Pattern.compile("&(?:#[0-9]+|#[xX][0-9A-Fa-f]+|[A-Za-z][A-Za-z0-9]*);");

    /* A quote keeps its own coordinates when a tool rendered its whitespace or masked a credential. */
    private static void locations(String text, String quote, Consumer<Match> found) {
        String needle = fold(quote, false).text;
        if (needle.isEmpty()) return;
        var direct = fold(text, false);
        if (emitMatches(text, direct, needle, found)) return;
        var unmarked = fold(MARKS.matcher(quote).replaceAll(""), false).text;
        if (!needle.equals(unmarked) && emitMatches(text, direct, unmarked, found)) return;
        if (quote.contains("***")) {
            var masked = fold(text, true);
            if (!emitMatches(text, masked, needle, found) && !needle.equals(unmarked))
                emitMatches(text, masked, unmarked, found);
        }
    }

    private static boolean emitMatches(String text, Folded body, String needle, Consumer<Match> found) {
        if (needle.isEmpty()) return false;
        int line = 1;
        int offset = 0;
        boolean matched = false;
        for (int at = body.text.indexOf(needle); at >= 0; at = body.text.indexOf(needle, at + 1)) {
            int start = body.starts[at];
            int end = body.ends[at + needle.length() - 1];
            while (offset < start) if (text.charAt(offset++) == '\n') line++;
            int last = line;
            for (int i = start; i < end; i++) if (text.charAt(i) == '\n') last++;
            found.accept(new Match(start, end, line, last));
            matched = true;
        }
        return matched;
    }

    private static Folded fold(String value, boolean redact) {
        var normalized = new StringBuilder(value.length());
        var starts = new int[value.length()];
        var ends = new int[value.length()];
        var redactions = redact ? CredentialForm.maskedRanges(value) : List.<CredentialForm.MaskedRange>of();
        int redaction = 0;
        int spaceAt = -1;
        var entity = ENTITY.matcher(value);
        for (int offset = 0; offset < value.length(); ) {
            while (redaction < redactions.size() && redactions.get(redaction).start() < offset) redaction++;
            int start = offset;
            String rendered;
            if (redaction < redactions.size() && redactions.get(redaction).start() == offset) {
                var match = redactions.get(redaction++);
                offset = match.end();
                rendered = match.replacement();
            } else if (value.charAt(offset) == '&'
                    && entity.region(offset, Math.min(value.length(), offset + 32))
                            .lookingAt()) {
                offset = entity.end();
                rendered = entity.group().equals("&apos;") ? "'" : HtmlUtils.htmlUnescape(entity.group());
            } else {
                rendered = value.substring(offset, ++offset);
            }
            for (int i = 0; i < rendered.length(); i++) {
                char next = rendered.charAt(i);
                if (Character.isWhitespace(next) || Character.isSpaceChar(next)) {
                    if (spaceAt < 0) spaceAt = start;
                    continue;
                }
                if (spaceAt >= 0 && !normalized.isEmpty()) {
                    starts[normalized.length()] = spaceAt;
                    ends[normalized.length()] = start;
                    normalized.append(' ');
                }
                starts[normalized.length()] = start;
                ends[normalized.length()] = offset;
                normalized.append(
                        switch (next) {
                            case '‘', '’' -> (char) 39;
                            case '“', '”' -> '"';
                            case '‐', '‑', '‒', '–', '—', '−' -> '-';
                            default -> next;
                        });
                spaceAt = -1;
            }
        }
        return new Folded(normalized.toString(), starts, ends);
    }

    private static boolean touchesLeftOutWords(String text, int start, int end) {
        for (int marker = text.indexOf(LeftOutWords.MARKER);
                marker >= 0 && marker < end;
                marker = text.indexOf(LeftOutWords.MARKER, marker + 1))
            if (marker + LeftOutWords.MARKER.length() > start) return true;
        return false;
    }

    private static String explanation(ReviewAssignmentSnapshot assignment, @Nullable String effect) {
        if (effect != null && !effect.isBlank()) return masked(effect);
        var definition = assignment.practice().definition();
        var reason = definition.guidance().whyItMatters();
        return masked(reason == null || reason.isBlank() ? summary(definition.criteria()) : reason);
    }

    private static String summary(String reason) {
        if (reason.length() <= 160) return reason;
        int end = Character.isHighSurrogate(reason.charAt(158)) ? 158 : 159;
        return reason.substring(0, end) + "…";
    }

    private static String masked(String value) {
        if (!StorableText.isStorable(value)) throw refuse("Remove invalid text characters from the answer.");
        return CredentialForm.withoutValues(value.strip());
    }

    private static @Nullable String maskedNullable(@Nullable String value) {
        return value == null ? null : masked(value);
    }
}
