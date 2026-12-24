package de.tum.cit.aet.hephaestus.reviews.review.admission.candidate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.DutyBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceiptStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultExample;
import de.tum.cit.aet.hephaestus.reviews.spi.SearchWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.WorsenedBasis;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class CandidateFixturesTest extends BaseUnitTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String FIXTURES = "practice-results/";

    @Test
    void shouldKeepTheScopeWhenCompleteReceiptsCoverEveryRange() throws IOException {
        var candidate = fixture("scoped-met.json");
        var coverage = CandidateParser.parse(candidate).coverage();
        var stored = MAPPER.valueToTree(coverage);
        assertThat(stored).isEqualTo(candidate.path("coverage"));
        assertThat(ResultCoverage.stored(MAPPER, stored)).isEqualTo(coverage);

        var receipt = (ObjectNode) candidate.path("coverage").path("receipts").get(0);
        receipt.put("status", "TRUNCATED");
        assertRefused(candidate, CandidateRefusal.COVERAGE_INCONSISTENT);
        receipt.put("status", "COMPLETE").put("version", "another-patch");
        assertRefused(candidate, CandidateRefusal.COVERAGE_INCONSISTENT);
    }

    @Test
    void shouldRefuseAScopeWhenItsCountsDisagreeWithItsRangesOrPaths() throws IOException {
        var valid = fixture("scoped-met.json");
        Map<String, Consumer<ObjectNode>> disagreements = Map.of(
                "a range starts inside the one before it",
                        scope -> range(scope, 1).put("start", 5).put("end", 6),
                "a range ends before it starts",
                        scope -> range(scope.put("linesIn", 2), 1).put("end", 8),
                "a range ends after the patch",
                        scope -> range(scope, 1).put("start", 16).put("end", 17),
                "the ranges hold fewer lines than the scope counts", scope -> scope.put("linesIn", 5),
                "more paths are excluded than files are left out", scope -> scope.put("filesOut", 0));

        disagreements.forEach((name, disagree) -> {
            var candidate = valid.deepCopy();
            disagree.accept(scope(candidate));
            assertCoverageInconsistent(candidate, name, "scope counts disagree");
        });

        var endsWithThePatch = valid.deepCopy();
        scope(endsWithThePatch).put("linesOut", 6);
        assertThat(CandidateParser.parse(endsWithThePatch)).isInstanceOf(MetCandidate.class);
    }

    @Test
    void shouldCountOnlyALineReadOfTheScopedPatchAsAReceiptForItsRange() throws IOException {
        var valid = fixture("scoped-met.json");
        Map<String, Consumer<ObjectNode>> otherReads = Map.of(
                "another path",
                        receipt -> receipt.put("path", "work/change/other.patch")
                                .put("sourcePath", "work/change/other.patch"),
                "another source path", receipt -> receipt.put("sourcePath", "work/change/other.patch"),
                "no line numbers", receipt -> receipt.remove(List.of("startLine", "endLine")));

        otherReads.forEach((name, change) -> {
            var candidate = valid.deepCopy();
            change.accept(receipt(candidate, 0));
            assertCoverageInconsistent(candidate, name, "needs read receipts");
        });

        var oneReadOfAllRanges = valid.deepCopy();
        receipt(oneReadOfAllRanges, 0).put("startLine", 1).put("endLine", 10);
        assertThat(CandidateParser.parse(oneReadOfAllRanges)).isInstanceOf(MetCandidate.class);
    }

    @Test
    void shouldRequireTheFindingOrQuestionThatJustifiesTheOutcome() {
        var coverage = new HostCoverage(true, List.of(), 0, 0, 0, List.of());
        assertThatThrownBy(() -> new NotMetCandidate(
                        "Name", "Ambiguous unit", List.of(), coverage, List.of(), null, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("problems");
        assertThatThrownBy(() ->
                        new CouldNotDetermineCandidate("Name", "Unknown unit", List.of(), coverage, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("question");
    }

    /** A new text of a result fails here until {@link Candidate#withWords} changes it or this test names it as exact. */
    @Test
    void shouldChangeEachTextThatTheSessionWroteAndNoOtherWhenTheWordsChange() {
        var source = new SourceKind("scm.pull-request.diff");
        var cited = new EvidenceCitation(
                source, "context/diff.patch", "src/App.java", CitationSide.NEW, null, 1, 1, "a quote", null, null);
        var coverage = new HostCoverage(
                true,
                List.of(),
                1,
                0,
                0,
                List.of(new ReadReceipt(
                        source, "repos/HEAD", ".", "v1", ReadReceiptStatus.SEARCHED, null, null, null, "word", 0)));
        var search = new SearchWarrant(List.of(source), "looked for", "a boundary", "the hits");
        var example = new ResultExample(cited, "a note");
        var questions = List.of(new OpenQuestion("a question", "what settles it", cited));
        var problems = Stream.of(
                        new IntroducedBasis(0, "a reason"),
                        new WorsenedBasis(0, 0, "a reason"),
                        new DutyBasis("a criterion", 0, "a reason"),
                        new StateBasis("a reason"))
                .map(basis -> new CandidateProblem(
                        "a-key", Severity.MINOR, "a problem", "why it is one", List.of(cited), basis, "a next step"))
                .toList();
        var changed = new TreeSet<String>();
        var exact = new TreeSet<String>();

        Stream.of(
                        new MetCandidate("a summary", "why", List.of(cited), coverage, example, search),
                        new NotMetCandidate(
                                "a summary", "why", List.of(), coverage, problems, example, search, questions),
                        new DoesNotApplyCandidate(
                                "a summary",
                                "why",
                                List.of(cited),
                                coverage,
                                new InapplicabilityWarrant(
                                        List.of(source), "a prerequisite", "what rules it out", "the hits")),
                        new CouldNotDetermineCandidate("a summary", "why", List.of(cited), coverage, search, questions))
                .map(candidate -> candidate.withWords(words -> "changed"))
                .forEach(candidate -> texts("", MAPPER.valueToTree(candidate), (field, text) -> {
                    if (text.equals("changed")) changed.add(field);
                    else exact.add(field);
                }));

        assertThat(changed)
                .containsExactlyInAnyOrder(
                        "summary",
                        "explanation",
                        "nextStep",
                        "note",
                        "openQuestion",
                        "wouldSettleIt",
                        "lookedFor",
                        "boundary",
                        "hits",
                        "ruledOutBy");
        assertThat(exact)
                .containsExactlyInAnyOrder(
                        "quote",
                        "criterionQuote",
                        "prerequisite",
                        "pattern",
                        "key",
                        "path",
                        "sourcePath",
                        "sourceKind",
                        "consulted",
                        "side",
                        "version",
                        "status",
                        "severity",
                        "type",
                        "source");
    }

    /** Each text of a JSON value with the name of its field; a text in a list has the name of the list. */
    private static void texts(String field, JsonNode json, BiConsumer<String, String> found) {
        if (json.isString()) found.accept(field, json.asString());
        else if (json.isArray()) json.forEach(item -> texts(field, item, found));
        else json.properties().forEach(entry -> texts(entry.getKey(), entry.getValue(), found));
    }

    private static final Map<String, Class<? extends Candidate>> CANDIDATES = Map.of(
            "candidate-met-with-example.json", MetCandidate.class,
            "candidate-not-applicable.json", DoesNotApplyCandidate.class,
            "candidate-not-met.json", NotMetCandidate.class,
            "candidate-undetermined.json", CouldNotDetermineCandidate.class);

    @Test
    void shouldParseEveryCandidateFixtureToItsOutcomeWhenTheFixtureIsValid() throws IOException {
        Map<String, JsonNode> fixtures = resources("candidate-*.json");
        assertThat(fixtures.keySet()).containsExactlyInAnyOrderElementsOf(CANDIDATES.keySet());

        fixtures.forEach((name, fixture) -> assertThat(CandidateParser.parse(fixture))
                .as(name)
                .isInstanceOf(Objects.requireNonNull(CANDIDATES.get(name))));
    }

    @Test
    void shouldRefuseMissingRequiredNestedTextWhenTheWireFieldIsAbsent() throws IOException {
        ObjectNode example = fixture("candidate-met-with-example.json");
        ((ObjectNode) example.path("example")).remove("note");
        assertRefused(example, CandidateRefusal.MALFORMED_CANDIDATE);
        ObjectNode problem = fixture("candidate-not-met.json");
        ((ObjectNode) problem.path("problems").get(0).path("basis")).remove("explanation");
        assertRefused(problem, CandidateRefusal.MALFORMED_CANDIDATE);
    }

    @Test
    void shouldKeepUnknownHostCoverageIncompleteWithoutInventingAReadFailure() throws IOException {
        ObjectNode candidate = fixture("host-coverage-unknown.json");
        HostCoverage coverage = (HostCoverage) CandidateParser.parse(candidate).coverage();
        assertThat(coverage.complete()).isFalse();
        assertThat(coverage.truncatedReads()).isZero();
        assertThat(coverage.failedReads()).isZero();
        assertThat(coverage.omitted()).isNotEmpty();

        candidate.put("outcome", "MET");
        evidence(candidate).remove("openQuestions");
        assertRefused(candidate, CandidateRefusal.MET_COVERAGE_INCOMPLETE);
    }

    @Test
    void shouldKeepSeverityOnEachProblem() throws IOException {
        NotMetCandidate candidate = (NotMetCandidate) CandidateParser.parse(fixture("candidate-not-met.json"));

        assertThat(candidate.problems())
                .extracting(CandidateProblem::severity)
                .containsExactly(Severity.MAJOR, Severity.MINOR);
        assertThat(candidate.example()).isNotNull();
        assertThat(candidate.openQuestions()).hasSize(1);
        assertThat(candidate.coverage()).isInstanceOf(HostCoverage.class);
        assertThat(((HostCoverage) candidate.coverage()).complete()).isFalse();
    }

    @Test
    void shouldParseEveryAdmissionCandidateWhenTheAdmissionRequestIsShared() throws IOException {
        JsonNode request = fixture("admission-request.json");
        List<JsonNode> candidates = new ArrayList<>();
        request.path("results").forEach(result -> candidates.add(result.path("candidate")));
        Map<String, JsonNode> fixtures = resources("candidate-*.json");

        assertThat(candidates)
                .allSatisfy(candidate -> assertThat(
                                CandidateParser.parse(candidate).outcome().name())
                        .isEqualTo(candidate.path("outcome").asString()))
                .as("admission-request.json carries the candidate fixtures unchanged")
                .containsExactlyInAnyOrderElementsOf(fixtures.values());
    }

    @Test
    void shouldRefuseInvalidWireValues() throws IOException {
        Map<String, JsonNode> invalid = resources("invalid-*.json");
        JsonNode sidecar = Objects.requireNonNull(invalid.remove("invalid-refusals.json"), "invalid-refusals.json");
        Map<String, String> codes = new LinkedHashMap<>();
        sidecar.properties()
                .forEach(entry -> codes.put(entry.getKey(), entry.getValue().asString()));

        assertThat(codes.keySet()).as("the sidecar names every invalid fixture").isEqualTo(invalid.keySet());
        invalid.forEach((name, fixture) -> {
            assertThatThrownBy(() -> CandidateParser.parse(fixture))
                    .as(name)
                    .isInstanceOfSatisfying(
                            CandidateRefusedException.class,
                            refused -> assertThat(refused.reasonCode()).as(name).isEqualTo(codes.get(name)));
        });
    }

    @Test
    void shouldReportAnEmptyListAsItsRuleWhenAListMustNameSomething() throws IOException {
        ObjectNode noQuestion = fixture("candidate-undetermined.json");
        evidence(noQuestion).putArray("openQuestions");
        assertRefused(noQuestion, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode nothingConsulted = fixture("candidate-met-with-example.json");
        ((ObjectNode) evidence(nothingConsulted).get("search")).putArray("consulted");
        assertRefused(nothingConsulted, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode noProblem = fixture("candidate-not-met.json");
        noProblem.putArray("problems");
        assertRefused(noProblem, CandidateRefusal.OUTCOME_PROBLEM_MISMATCH);

        ObjectNode emptyProblemsOnMet = fixture("candidate-met-with-example.json");
        emptyProblemsOnMet.putArray("problems");
        assertRefused(emptyProblemsOnMet, CandidateRefusal.OUTCOME_PROBLEM_MISMATCH);

        ObjectNode omitsNothing = fixture("candidate-not-met.json");
        ((ObjectNode) omitsNothing.get("coverage")).putArray("omitted");
        assertRefused(omitsNothing, CandidateRefusal.COVERAGE_INCONSISTENT);
    }

    @Test
    void shouldRefuseAsMalformedWhenACitationBreaksItsShape() throws IOException {
        ObjectNode backwards = fixture("candidate-met-with-example.json");
        firstCitation(backwards).put("startLine", 9).put("endLine", 8);
        assertRefused(backwards, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode emptySource = fixture("candidate-met-with-example.json");
        firstCitation(emptySource).put("sourceKind", "");
        assertRefused(emptySource, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode emptySourcePath = fixture("candidate-met-with-example.json");
        firstCitation(emptySourcePath).put("sourcePath", "");
        assertRefused(emptySourcePath, CandidateRefusal.MALFORMED_CANDIDATE);
    }

    @Test
    void shouldAcceptBoundedCitationCoordinatesAndRefuseOversizedValues() throws IOException {
        var bounded = fixture("candidate-met-with-example.json");
        firstCitation(bounded)
                .put("sourcePath", "x".repeat(4096))
                .put("path", "y".repeat(4096))
                .put("commit", "r".repeat(1024));
        assertThat(CandidateParser.parse(bounded)).isInstanceOf(MetCandidate.class);
        var longSourcePath = bounded.deepCopy();
        firstCitation(longSourcePath).put("sourcePath", "x".repeat(4097));
        assertRefused(longSourcePath, CandidateRefusal.MALFORMED_CANDIDATE);
        var longPath = bounded.deepCopy();
        firstCitation(longPath).put("path", "y".repeat(4097));
        assertRefused(longPath, CandidateRefusal.MALFORMED_CANDIDATE);
        var longCommit = bounded.deepCopy();
        firstCitation(longCommit).put("commit", "r".repeat(1025));
        assertRefused(longCommit, CandidateRefusal.MALFORMED_CANDIDATE);
    }

    @Test
    void shouldBoundLineNumbersAsTheRunnerDoesWhenACitationIsRead() throws IOException {
        ObjectNode zero = fixture("candidate-met-with-example.json");
        firstCitation(zero).put("startLine", 0);
        assertRefused(zero, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode pastInt = fixture("candidate-met-with-example.json");
        firstCitation(pastInt).put("endLine", Integer.MAX_VALUE + 1L);
        assertRefused(pastInt, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode fraction = fixture("candidate-met-with-example.json");
        firstCitation(fraction).put("endLine", 72.5);
        assertRefused(fraction, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode last = fixture("candidate-met-with-example.json");
        firstCitation(last).put("startLine", Integer.MAX_VALUE).put("endLine", Integer.MAX_VALUE);
        assertThat(CandidateParser.parse(last)).isInstanceOf(MetCandidate.class);

        ObjectNode integralDouble = fixture("candidate-met-with-example.json");
        firstCitation(integralDouble).put("startLine", 72.0).put("endLine", 72.0);
        assertThat(CandidateParser.parse(integralDouble)).isInstanceOf(MetCandidate.class);
    }

    @Test
    void shouldRefuseAsMalformedWhenAProblemPartExceedsTheBoundTheRunnerUses() throws IOException {
        ObjectNode longBasis = fixture("candidate-not-met.json");
        basis(longBasis).put("explanation", "x".repeat(CandidateLimits.PROBLEM_EXPLANATION_CHARS + 1));
        assertRefused(longBasis, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode longCriterion = fixture("candidate-not-met.json");
        basis(longCriterion)
                .put("type", "duty")
                .put("criterionQuote", "x".repeat(CandidateLimits.QUOTE_CHARS + 1))
                .put("event", 0)
                .remove("head");
        assertRefused(longCriterion, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode notSlug = fixture("candidate-not-met.json");
        problem(notSlug, 0).put("key", "Swallowed-Timeout");
        assertRefused(notSlug, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode sameKey = fixture("candidate-not-met.json");
        problem(sameKey, 0).put("key", "swallowed-error");
        problem(sameKey, 1).put("key", "swallowed-error");
        assertRefused(sameKey, CandidateRefusal.DUPLICATE_PROBLEM_KEY);
    }

    @Test
    void shouldRefuseAsMalformedWhenAnOmissionOrWarrantExceedsItsBound() throws IOException {
        ObjectNode twoLines = fixture("candidate-not-met.json");
        omission(twoLines).put("what", "lines of the export client\nbeyond the read limit");
        assertRefused(twoLines, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode longWhat = fixture("candidate-not-met.json");
        omission(longWhat).put("what", "x".repeat(CandidateLimits.SUMMARY_CHARS + 1));
        assertRefused(longWhat, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode longItem = fixture("candidate-not-met.json");
        omission(longItem).putArray("items").add("x".repeat(CandidateLimits.WARRANT_FIELD_CHARS + 1));
        assertRefused(longItem, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode longConsulted = fixture("candidate-met-with-example.json");
        ((ObjectNode) evidence(longConsulted).get("search"))
                .putArray("consulted")
                .add("x".repeat(CandidateLimits.WARRANT_FIELD_CHARS + 1));
        assertRefused(longConsulted, CandidateRefusal.MALFORMED_CANDIDATE);
    }

    @Test
    void shouldRefuseAnUnknownKeyButNameTheOutcomeRuleWhenAKnownKeySitsOnTheWrongOutcome() throws IOException {
        ObjectNode unknownKey = fixture("candidate-met-with-example.json");
        unknownKey.put("confidence", "high");
        assertRefused(unknownKey, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode nullOptional = fixture("candidate-not-met.json");
        nullOptional.putNull("severity");
        assertRefused(nullOptional, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode severityOnMet = fixture("candidate-met-with-example.json");
        severityOnMet.put("severity", "MINOR");
        assertRefused(severityOnMet, CandidateRefusal.MALFORMED_CANDIDATE);
    }

    @Test
    void shouldCountCandidateBytesAsJavaScriptWritesThemWhenTheTreeHoldsDoublesOrSurrogates() {
        ObjectNode value = MAPPER.createObjectNode()
                .put("a", 3.0)
                .put("b", "\uD83D\uDE00\u00e9\n")
                .put("c", "\uD800");
        String javaScript = "{\"a\":3,\"b\":\"\uD83D\uDE00\u00e9\\n\",\"c\":\"\\ud800\"}";

        assertThat(CandidateParser.javaScriptJsonBytes(value))
                .isEqualTo(javaScript.getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void shouldRefuseMissingRequiredCreatorsAndWrongScalarsWhenTypedBindingRuns() throws IOException {
        ObjectNode missingLine = fixture("candidate-met-with-example.json");
        firstCitation(missingLine).remove("startLine");
        assertRefused(missingLine, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode missingBasisIndex = fixture("candidate-not-met.json");
        basis(missingBasisIndex).remove("head");
        assertRefused(missingBasisIndex, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode numericText = fixture("candidate-met-with-example.json");
        numericText.put("summary", 42);
        assertRefused(numericText, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode numericEnum = fixture("candidate-not-met.json");
        problem(numericEnum, 0).put("severity", 0);
        assertRefused(numericEnum, CandidateRefusal.MALFORMED_CANDIDATE);
    }

    @Test
    void shouldRefuseExplicitNullAndForgedProofWhenOptionalCitationKeysArePresent() throws IOException {
        ObjectNode nullCommit = fixture("candidate-met-with-example.json");
        firstCitation(nullCommit).putNull("commit");
        assertRefused(nullCommit, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode forgedProof = fixture("candidate-met-with-example.json");
        firstCitation(forgedProof).putObject("verification").put("status", "MATCHED");
        assertRefused(forgedProof, CandidateRefusal.MALFORMED_CANDIDATE);

        ObjectNode forgedAnchor = fixture("candidate-met-with-example.json");
        firstCitation(forgedAnchor).putObject("anchor").put("elementId", "1:1");
        assertRefused(forgedAnchor, CandidateRefusal.MALFORMED_CANDIDATE);
    }

    @Test
    void shouldRefuseCoverageThatTheHostDidNotMeasureWhenAnyOutcomeCarriesIt() throws IOException {
        for (String name : CANDIDATES.keySet()) {
            ObjectNode candidate = fixture(name);
            candidate
                    .putObject("coverage")
                    .put("source", "claimed")
                    .put("selected", 1)
                    .put("checked", 1)
                    .put("total", 1)
                    .put("complete", true);
            assertRefused(candidate, CandidateRefusal.MALFORMED_CANDIDATE);
        }
    }

    @Test
    void shouldNameTheInvalidFieldAndConstraintWithoutItsValue() throws IOException {
        var candidate = fixture("candidate-met-with-example.json");
        String rejected = "private text\nfrom captured work";
        candidate.put("summary", rejected);
        assertThatThrownBy(() -> CandidateParser.parse(candidate))
                .isInstanceOf(CandidateRefusedException.class)
                .hasMessageContaining("summary (Pattern)")
                .hasMessageNotContaining(rejected);
    }

    @Test
    void shouldRejectExplicitNullsButAllowAbsentOptionalsAndRequiredNullableTotal() throws IOException {
        var valid = fixture("candidate-met-with-example.json");
        firstCitation(valid).remove("commit");
        assertThat(CandidateParser.parse(valid)).isInstanceOf(MetCandidate.class);
        for (var key : List.of("example", "problems")) {
            var explicit = valid.deepCopy();
            explicit.putNull(key);
            assertRefused(explicit, CandidateRefusal.MALFORMED_CANDIDATE);
        }
        var nullElement = valid.deepCopy();
        ((ArrayNode) nullElement.path("citations")).addNull();
        assertRefused(nullElement, CandidateRefusal.MALFORMED_CANDIDATE);
        var falseTotal = valid.deepCopy();
        evidence(falseTotal).putNull("total");
        assertRefused(falseTotal, CandidateRefusal.MALFORMED_CANDIDATE);
    }

    private static void assertRefused(JsonNode value, CandidateRefusal expected) {
        assertThatThrownBy(() -> CandidateParser.parse(value))
                .isInstanceOfSatisfying(
                        CandidateRefusedException.class,
                        refused -> assertThat(refused.refusal()).isEqualTo(expected));
    }

    private static void assertCoverageInconsistent(JsonNode value, String name, String reason) {
        assertThatThrownBy(() -> CandidateParser.parse(value))
                .as(name)
                .hasMessageContaining(reason)
                .isInstanceOfSatisfying(
                        CandidateRefusedException.class,
                        refused -> assertThat(refused.refusal()).isEqualTo(CandidateRefusal.COVERAGE_INCONSISTENT));
    }

    private static ObjectNode scope(ObjectNode candidate) {
        return (ObjectNode) candidate.path("coverage").path("scope");
    }

    private static ObjectNode range(ObjectNode scope, int index) {
        return (ObjectNode) scope.path("ranges").get(index);
    }

    private static ObjectNode receipt(ObjectNode candidate, int index) {
        return (ObjectNode) candidate.path("coverage").path("receipts").get(index);
    }

    private static ObjectNode evidence(ObjectNode candidate) {
        return (ObjectNode) candidate.get("evidence");
    }

    private static ObjectNode firstCitation(ObjectNode candidate) {
        return (ObjectNode) candidate.get("citations").get(0);
    }

    private static ObjectNode problem(ObjectNode candidate, int index) {
        return (ObjectNode) candidate.get("problems").get(index);
    }

    private static ObjectNode basis(ObjectNode candidate) {
        return (ObjectNode) problem(candidate, 0).get("basis");
    }

    private static ObjectNode omission(ObjectNode candidate) {
        return (ObjectNode) ((ArrayNode) candidate.get("coverage").get("omitted")).get(0);
    }

    private static ObjectNode fixture(String name) throws IOException {
        try (InputStream in = CandidateFixturesTest.class.getResourceAsStream("/" + FIXTURES + name)) {
            return (ObjectNode) MAPPER.readTree(Objects.requireNonNull(in, name));
        }
    }

    private static Map<String, JsonNode> resources(String pattern) throws IOException {
        Map<String, JsonNode> found = new LinkedHashMap<>();
        Resource[] resources =
                new PathMatchingResourcePatternResolver().getResources("classpath:" + FIXTURES + pattern);
        for (Resource resource : resources) {
            try (InputStream in = resource.getInputStream()) {
                found.put(Objects.requireNonNull(resource.getFilename()), MAPPER.readTree(in));
            }
        }
        return found;
    }
}
