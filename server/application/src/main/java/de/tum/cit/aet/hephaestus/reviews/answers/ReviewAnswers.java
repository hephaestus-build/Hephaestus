package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.handler.AnswerAdmission;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ReviewJobOutput;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CapturedEvidence;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerdict;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultExample;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.SearchWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.work.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnServerRole
public class ReviewAnswers {
    /** The limits of {@code lib/result.ts}, which has an agent correct its answer before it gets here. */
    private static final int MAX_WHAT_CHARS = 1_000;

    private static final int MAX_WHY_CHARS = 2_900;
    private static final int MAX_REASON_CHARS = 4_000;

    private final Map<ItemKind, CitationVerifier> verifiers;
    private final ClasspathSourceCatalogRegistry catalogs;
    private final ObjectMapper mapper;
    private final AnswerAdmission answerAdmission;
    private final ResultAdmissionService admission;
    private final ReviewJobAssignments assignments;
    private final EvidenceFileReads files;
    private final Validator validator;
    private final ItemDescriptorRegistry descriptors;

    public ReviewAnswers(
            List<CitationVerifier> verifiers,
            ClasspathSourceCatalogRegistry catalogs,
            ObjectMapper mapper,
            AnswerAdmission answerAdmission,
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
        this.answerAdmission = answerAdmission;
        this.admission = admission;
        this.assignments = assignments;
        this.files = files;
        this.validator = validator;
        this.descriptors = descriptors;
    }

    List<Answer.CheckedEvidence> evidence(AdmissionIdentity identity, Answer.EvidenceRequest request) {
        return answerAdmission
                .<List<Answer.CheckedEvidence>>readAnswer(identity, job -> {
                    var assignment = assignments.load(job).getFirst();
                    var paths = new HashSet<String>();
                    for (var value : request.values()) paths.add(value.path().strip());
                    var index = files.prepareManifest(job, paths, null);
                    var check = prepareCheck(assignment);
                    return () -> checkedEvidence(
                            new Capture(
                                    new ReviewJobOutput.AttemptEvidence(job, files, true),
                                    assignment,
                                    index.get().index(),
                                    check),
                            request);
                })
                .orElseGet(() -> request.values().stream()
                        .map(_ -> new Answer.CheckedEvidence(
                                null, "The submitted version ended before it could be read."))
                        .toList());
    }

    private List<Answer.CheckedEvidence> checkedEvidence(Capture captured, Answer.EvidenceRequest request) {
        return request.values().stream()
                .map(value -> {
                    try {
                        var citation = captured.locate(value);
                        return new Answer.CheckedEvidence(
                                new Answer.Place(
                                        citation.path(),
                                        citation.startLine(),
                                        citation.endLine(),
                                        citation.shownQuote(),
                                        citation.sourceKind().value(),
                                        citation.change(),
                                        citation.by(),
                                        request.call(),
                                        citation.anchor() == null
                                                ? captured.writerLabels.get(citation)
                                                : citation.anchor().labelAtCapture()),
                                null);
                    } catch (JobDeliveryException refused) {
                        return new Answer.CheckedEvidence(null, refused.getMessage());
                    }
                })
                .toList();
    }

    public void save(AdmissionIdentity identity, String practice, Answer.End end, Runnable requireAuthority) {
        save(identity, practice, mapper.valueToTree(end), requireAuthority);
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // The parser can quote captured work from the answer.
    void save(AdmissionIdentity identity, String practice, JsonNode body, Runnable requireAuthority) {
        answerAdmission.saveAnswer(identity, practice, body, requireAuthority, (job, assignment, earlierPaths) -> {
            try {
                var end = mapper.treeToValue(body, Answer.End.class);
                if (end == null
                        || !validator.validate(end).isEmpty()
                        || (end.failure() == null) == (end.results() == null)
                        || (end.results() == null) != (end.facts() == null))
                    throw refuse("Give results with their facts or one failure.");
                var failure = end.failure();
                if (failure != null)
                    return () -> new AnswerAdmission.PracticeEnd(
                            List.of(),
                            stop(job, assignment, failure.reason()),
                            masked(failure.at() == null ? failure.message() : failure.at() + " " + failure.message()),
                            null);
                var results = Objects.requireNonNull(end.results());
                if (results.isEmpty()
                        || results.stream()
                                        .map(Answer.Result::person)
                                        .distinct()
                                        .count()
                                != results.size()) throw refuse("Give one result per person.");
                var paths = new HashSet<>(earlierPaths);
                for (var result : results) {
                    for (var citation : result.citations())
                        paths.add(citation.path().strip());
                    for (var problem : result.findings())
                        for (var citation : problem.evidence())
                            paths.add(citation.path().strip());
                    var example = result.example();
                    if (example != null) paths.add(example.evidence().path().strip());
                }
                var kind = assignment.item().kind();
                var verifier = verifiers.get(kind);
                var index = files.prepareManifest(
                        job, paths, verifier == null || earlierPaths.isEmpty() ? null : verifier.changeSource(kind));
                var check = prepareCheck(assignment);
                var input = ReviewInputFiles.fromCapture(mapper, job.getCapture());
                var model = input == null
                        ? null
                        : input.path("models").path("strong").path("id").asString(null);
                var facts = Objects.requireNonNull(end.facts());
                var measured = new WorkflowFacts(facts.read(), facts.agents(), facts.notCaptured(), model);
                return () -> {
                    var selected = index.get();
                    var captured = new Capture(
                            new ReviewJobOutput.AttemptEvidence(job, files, true), assignment, selected.index(), check);
                    return new AnswerAdmission.PracticeEnd(
                            results.stream()
                                    .map(result -> captured.candidate(result, measured))
                                    .toList(),
                            null,
                            null,
                            selected);
                };
            } catch (JacksonException invalid) {
                throw refuse("Give results with their facts or one failure.");
            }
        });
    }

    void end(
            AdmissionIdentity identity,
            Runnable requireAuthority,
            Predicate<ReviewJob> handOn,
            Consumer<ReviewJob> complete) {
        admission.finishAnswers(identity, requireAuthority, handOn, complete);
    }

    private ReviewStopReason stop(ReviewJob job, ReviewAssignmentSnapshot assignment, Answer.FailureReason reason) {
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
        };
    }

    private static JobDeliveryException refuse(String correction) {
        return new JobDeliveryException(correction);
    }

    private record Occurrence(EvidenceCitation citation, int offset) {}

    @Nullable
    Function<CitationCheck, CitationVerdict> prepareCheck(ReviewAssignmentSnapshot assignment) {
        var verifier = verifiers.get(assignment.item().kind());
        return verifier == null ? null : verifier.prepare(assignment.item(), assignment.version());
    }

    final class Capture {
        private final ReviewEvidence files;
        private final ReviewAssignmentSnapshot assignment;
        private final CapturedEvidence evidence;
        private final @Nullable CitationVerifier verifier;
        private final @Nullable SourceKind change;
        private final @Nullable Function<CitationCheck, CitationVerdict> checkCitation;
        private final Map<Answer.Evidence, EvidenceCitation> verified = new HashMap<>();
        private final Map<EvidenceCitation, String> writerLabels = new HashMap<>();

        Capture(
                ReviewEvidence files,
                ReviewAssignmentSnapshot assignment,
                JobFolderIndex index,
                @Nullable Function<CitationCheck, CitationVerdict> check) {
            this.files = files;
            this.assignment = assignment;
            this.evidence = CapturedEvidence.of(index);
            var kind = assignment.item().kind();
            this.verifier = verifiers.get(kind);
            this.checkCitation = check;
            this.change = verifier == null ? null : verifier.changeSource(kind);
        }

        ResultCandidate candidate(Answer.Result result, WorkflowFacts facts) {
            if (!assignment.practiceSlug().equals(result.practice())) throw refuse("Choose the practice being saved.");
            var person = result.person();
            Long account = person == null
                    ? null
                    : assignment.people().stream()
                            .filter(id -> id.toString().equals(person))
                            .findFirst()
                            .orElseThrow(() -> refuse("Choose a person of this practice."));
            if (account == null && !assignment.people().isEmpty()) throw refuse("Say whose result it is.");
            if ((result.outcome() == ResultOutcome.NOT_MET) != (result.problems() != null)
                    || (result.outcome() == ResultOutcome.NOT_MET
                            && (result.findings().isEmpty() || result.evidence() != null))
                    || (result.example() != null && result.outcome() != ResultOutcome.MET)
                    || (result.open() != null && result.outcome() != ResultOutcome.COULD_NOT_DETERMINE))
                throw refuse("Give the fields for this outcome.");
            var problems = new ArrayList<ProblemCandidate>();
            var missing = new ArrayList<String>();
            for (var problem : result.findings()) {
                if (problem.missing() != null) missing.add(masked(problem.missing()));
                String what = within(masked(problem.what()), MAX_WHAT_CHARS, "what is seen");
                String why = within(explanation(assignment, problem.why()), MAX_WHY_CHARS, "why it matters");
                problems.add(new ProblemCandidate(
                        problems.size(),
                        null,
                        problem.severity(),
                        summary(what),
                        what.equals(summary(what)) ? why : what + "\n\n" + why,
                        problem.evidence().stream().map(this::locate).toList(),
                        new StateBasis(""),
                        null));
            }
            var reason = within(masked(result.reason()), MAX_REASON_CHARS, "the reason");
            var example = result.example();
            var evidence = new ResultEvidence(
                    result.citations().stream().map(this::locate).toList(),
                    missing.isEmpty()
                            ? null
                            : new SearchWarrant(List.of(), String.join(", ", missing), "Captured work", null),
                    result.outcome() == ResultOutcome.DOES_NOT_APPLY
                            ? new InapplicabilityWarrant(List.of(), "The practice applies", reason, null)
                            : null,
                    result.questions().stream()
                            .map(q -> new OpenQuestion(masked(q.question()), maskedNullable(q.settledBy()), null))
                            .toList());
            return new ResultCandidate(
                    assignment.id().practiceId(),
                    assignment.practice().practiceVersionId(),
                    assignment.item().itemId(),
                    assignment.version().value(),
                    // Only a practice about a role lists people, so each person holds that role.
                    account == null
                            ? About.WORK
                            : About.account(
                                    account,
                                    Objects.requireNonNull(assignment.practice().about())
                                            .name()),
                    result.outcome(),
                    summary(reason),
                    reason,
                    evidence,
                    example == null ? null : new ResultExample(locate(example.evidence()), masked(example.note())),
                    facts,
                    problems);
        }

        EvidenceCitation locate(Answer.Evidence value) {
            var prior = verified.get(value);
            if (prior != null) return prior;
            String path = value.path().strip();
            String quote = value.quote().strip();
            Map<String, CitableText> texts = new LinkedHashMap<>();
            for (var source : evidence.availableSources()) {
                var contract = catalogs.current().source(source).orElse(null);
                if (contract == null
                        || !contract.appliesTo(assignment.item().kind().value())
                        || !catalogs.isSourceUsePermitted(source, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)
                        || !evidence.availableSources().contains(source)) continue;
                for (var text : evidence.textsAt(source, path)) {
                    if (text.commit() == null && contract.citation().commit() == CitationRequirement.REQUIRED) continue;
                    if (text.commit() != null && contract.citation().commit() == CitationRequirement.FORBIDDEN)
                        continue;
                    if (text.side() == CitationSide.OLD
                            && (verifier == null || contract.citation().side() == CitationRequirement.FORBIDDEN))
                        continue;
                    String key = text.source() + "\n" + text.stagedPath();
                    texts.merge(key, text, (first, second) -> first.commit() != null ? first : second);
                }
            }

            var matches = new ArrayList<Occurrence>(2);
            var onLine = new ArrayList<Occurrence>(2);
            String actualLine = null;
            for (var text : texts.values()) {
                var body = files.readText(text.stagedPath(), text.sha256()).orElse(null);
                if (body == null) continue;
                if (actualLine == null) {
                    var nearest = body.lines()
                            .skip(value.line() == null ? 0L : value.line() - 1L)
                            .findFirst()
                            .orElse("");
                    if (value.line() == null || nearest.isBlank()) {
                        var words = Set.copyOf(List.of(quote.split("\\s+")));
                        nearest = body.lines()
                                .filter(line -> !line.contains(LeftOutWords.MARKER))
                                .max(Comparator.comparingLong(line -> Stream.of(line.split("\\s+"))
                                        .filter(words::contains)
                                        .count()))
                                .orElse("");
                    }
                    if (!nearest.isBlank() && !nearest.contains(LeftOutWords.MARKER))
                        actualLine = summary(CredentialForm.mask(nearest));
                }
                var source = new SourceKind(text.source());
                String witness = sourcePath(source, text);
                if (witness.isEmpty()) continue;
                var contract = catalogs.requireSource(source).citation();
                var citationSide = contract.side() == CitationRequirement.FORBIDDEN ? null : text.side();
                locations(body, quote, match -> {
                    if (evidence.leftWordsOut(source) && touchesLeftOutWords(body, match.start(), match.end())) {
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
            if (matches.isEmpty())
                throw refuse(
                        actualLine == null
                                ? "Quote text from the captured work at " + path + "."
                                : "Quote the captured line “" + actualLine + "”.");
            var occurrence = onLine.isEmpty() ? matches.getFirst() : onLine.getFirst();
            // The same words can stand in two messages or on two cards. Without the right line nobody knows which was
            // meant.
            boolean onePlace = onLine.isEmpty() ? matches.size() == 1 : onLine.size() == 1;
            var citation = occurrence.citation();
            String by = null;
            String changed = null;
            if (verifier != null) {
                var check = domainCheck(List.of(citation));
                var verdict = Objects.requireNonNull(checkCitation).apply(check);
                if (!verdict.refusals().isEmpty())
                    throw refuse(verdict.refusals().getFirst().message());
                var anchor = verdict.anchors().get(0);
                if (anchor != null && onePlace) citation = citation.withAnchor(anchor);
                if (change != null)
                    changed = !verifier.hasChangedLine(check)
                            ? "unchanged"
                            : citation.side() == CitationSide.OLD ? "removed" : "added";
                var input = ReviewInputFiles.fromCapture(mapper, files.capture());
                if (input != null && onePlace) {
                    var writer = verifier.writer(citation, occurrence.offset(), this::readRecord);
                    if (writer != null)
                        for (var person : input.path("people"))
                            if (person.path("identities").valueStream().anyMatch(id -> writer.equals(id.asString())))
                                by = person.path("id").asString();
                }
            }
            citation = citation.located(changed, by, value.call());
            String writer = onePlace ? writerLabel(occurrence) : null;
            if (writer != null) writerLabels.put(citation, writer);
            verified.put(value, citation);
            return citation;
        }

        private @Nullable String writerLabel(Occurrence occurrence) {
            if (verifier == null) return null;
            var writer = verifier.writerLabel(occurrence.citation(), occurrence.offset(), this::readRecord);
            return writer == null ? null : summary(masked(writer));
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

        private @Nullable String readRecord(String record) {
            var proof = evidence.files().get(record);
            return proof == null ? null : files.readText(record, proof.sha256()).orElse(null);
        }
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
        var practice = assignment.practice();
        var reason = practice.whyItMatters();
        return masked(
                reason == null || reason.isBlank()
                        ? summary(practice.definition().criteria())
                        : reason);
    }

    private static String within(String value, int limit, String part) {
        if (value.length() > limit) throw refuse("Shorten " + part + " to " + limit + " characters.");
        return value;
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
