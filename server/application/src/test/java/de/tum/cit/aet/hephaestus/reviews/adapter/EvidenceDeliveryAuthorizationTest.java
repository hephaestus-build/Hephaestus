package de.tum.cit.aet.hephaestus.reviews.adapter;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.withoutSourceKinds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.context.CitedSourceAccess;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmittedResultFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultEvidenceQueryService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultPermits;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class EvidenceDeliveryAuthorizationTest extends BaseUnitTest {
    @Test
    void keepsVerifiedDeliveryIndependentOfRuntimeJobRetention() {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(mock(ProblemRepository.class)));
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .developerId(2L)
                .evidence(AdmittedResultFixtures.evidence("docs.document.core"))
                .build();
        when(access.permitsAll(1, List.of(result.facts()), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Set.of(result.getId()));
        when(sources.isSourceUsePermitted(any(), eq(SourceUsePurpose.CONVERSATIONAL_MENTORING)))
                .thenReturn(true);
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .containsExactly(result.getId());
        result = resultBuilder(result).evidenceVersion((short) 0).build();
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isEmpty();
        when(access.permitsAll(1, List.of(result.facts()), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Set.of());
        assertThat(ResultPermits.permits(authorization, 1, result, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertThat(ResultPermits.permits(authorization, 9, result, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
    }

    @Test
    void shouldReadMigratedWordsWithoutCertifyingThemForNewUse() {
        var access = mock(CitedSourceAccess.class);
        var authorization = new EvidenceDeliveryAuthorization(
                mock(ClasspathSourceCatalogRegistry.class), access, evidence(mock(ProblemRepository.class)));
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .evidenceVersion((short) 0)
                .build();
        when(access.permitsAllHistory(1, List.of(result.facts()), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .thenReturn(Set.of(result.getId()));
        assertThat(ResultPermits.permits(authorization, 1, result, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
        assertThat(ResultPermits.permits(authorization, 1, result, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
        assertThat(ResultPermits.permits(authorization, 1, result, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertThat(ResultPermits.permits(authorization, 2, result, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldAuthorizeProblemOnlyProofWhenEveryCitationAndLiveAccessPermitUse(SourceUsePurpose purpose) {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var problems = mock(ProblemRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(problems));
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .developerId(2L)
                .outcome(ResultOutcome.NOT_MET)
                .evidence(new JsonMapper().readTree("{\"citations\":[],\"openQuestions\":[]}"))
                .build();
        var problem = Problem.builder()
                .workspaceId(1)
                .resultId(result.getId())
                .citations(
                        AdmittedResultFixtures.evidence("scm.pull-request.core").path("citations"))
                .build();
        stubProblems(problems, result.getId(), List.of(problem));
        when(access.permitsAll(1, List.of(result.facts()), purpose)).thenReturn(Set.of(result.getId()));
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);

        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .containsExactly(result.getId());
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(false);
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .isEmpty();
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .containsExactly(result.getId());
        when(access.permitsAll(1, List.of(result.facts()), purpose)).thenReturn(Set.of());
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .isEmpty();
    }

    /**
     * The proof a history row carries and whether a decision on it asks the source check. Unnamed sources and a result
     * that rests on no source are withheld before any source is asked.
     */
    record ProofCase(String name, String evidence, boolean problemCites, boolean asksSources) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Arguments> proofCases() {
        var cited = "{\"citations\":[{\"sourceKind\":\"scm.pull-request.diff\"}]}";
        var unnamed = "{\"citations\":[{\"sourceKind\":7}]}";
        var none = "{\"citations\":[],\"openQuestions\":[]}";
        var pathCheck = "{\"citations\":[],\"inapplicability\":{\"consulted\":[\"scm.pull-request.diff\"]}}";
        var unnamedConsulted = "{\"citations\":[],\"inapplicability\":{\"consulted\":[7]}}";
        var cases = List.of(
                new ProofCase("cited", cited, false, true),
                new ProofCase("cited, with a cited problem", cited, true, true),
                new ProofCase("unnamed citation", unnamed, false, false),
                new ProofCase("unnamed citation, with a cited problem", unnamed, true, false),
                new ProofCase("no source", none, false, false),
                new ProofCase("only a cited problem", none, true, true),
                new ProofCase("path check", pathCheck, false, true),
                new ProofCase("path check, with a cited problem", pathCheck, true, true),
                new ProofCase("unnamed consulted source", unnamedConsulted, false, false),
                new ProofCase("unnamed consulted source, with a cited problem", unnamedConsulted, true, false));
        return Stream.of(SourceUsePurpose.values())
                .flatMap(purpose -> cases.stream().map(proof -> Arguments.of(purpose, proof)));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("proofCases")
    void shouldDecideFromTheSourceKindsAndWithholdARowWithoutThem(SourceUsePurpose purpose, ProofCase proof) {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var problems = mock(ProblemRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(problems));
        var full = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .developerId(2L)
                .outcome(ResultOutcome.NOT_MET)
                .evidence(new JsonMapper().readTree(proof.evidence()))
                .build();
        when(access.permitsAll(eq(1L), anyCollection(), eq(purpose))).thenReturn(Set.of(full.getId()));
        stubProblems(
                problems,
                full.getId(),
                proof.problemCites()
                        ? List.of(Problem.builder()
                                .workspaceId(1)
                                .resultId(full.getId())
                                .citations(AdmittedResultFixtures.evidence("docs.document.core")
                                        .path("citations"))
                                .build())
                        : List.of());
        var facts = full.facts();

        // A history row that recorded no source kinds is withheld before any source is asked.
        assertThat(authorization.permitsAll(1, List.of(withoutSourceKinds(facts)), purpose))
                .isEmpty();
        if (!proof.asksSources()) {
            assertThat(authorization.permitsAll(1, List.of(facts), purpose)).isEmpty();
            verifyNoInteractions(sources);
            return;
        }
        for (boolean permitted : List.of(false, true)) {
            when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(permitted);
            assertThat(authorization.permitsAll(1, List.of(facts), purpose))
                    .isEqualTo(permitted ? Set.of(full.getId()) : Set.of());
        }
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldRejectDamagedProblemProofEvenWhenResultCitationsAreVerified(SourceUsePurpose purpose) {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var problems = mock(ProblemRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(problems));
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .outcome(ResultOutcome.NOT_MET)
                .evidence(AdmittedResultFixtures.evidence("scm.pull-request.core"))
                .build();
        // Every source is usable, so only the proof itself can refuse the delivery.
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);
        when(access.permitsAll(1, List.of(result.facts()), purpose)).thenReturn(Set.of(result.getId()));
        var intact = AdmittedResultFixtures.evidence("scm.pull-request.core").path("citations");
        stubProblems(problems, result.getId(), List.of(problem(result, intact)));
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .containsExactly(result.getId());

        var damaged = new JsonMapper()
                .convertValue(AdmittedResultFixtures.evidence("scm.pull-request.core"), ObjectNode.class);
        damaged.withObject("/citations/0/verification").put("quoteSha256", "0".repeat(64));
        stubProblems(problems, result.getId(), List.of(problem(result, damaged.path("citations"))));
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldCheckEachCitedSourceForANewDeliveryNotOnlyTheRecordedKinds(SourceUsePurpose purpose) {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var problems = mock(ProblemRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(problems));
        // Recorded kinds that disagree with the citations: only the citations decide a new delivery.
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .outcome(ResultOutcome.NOT_MET)
                .evidence(AdmittedResultFixtures.evidence("scm.pull-request.core"))
                .recordedSourceKinds(new String[] {"docs.document.core"})
                .build();
        stubProblems(problems, result.getId(), List.of());
        when(access.permitsAll(1, List.of(result.facts()), purpose)).thenReturn(Set.of(result.getId()));
        when(sources.isSourceUsePermitted(new SourceKind("docs.document.core"), purpose))
                .thenReturn(true);

        assertThat(authorization.permitsAll(1, List.of(result.facts()), purpose))
                .containsExactly(result.getId());
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldShowAResultThatOnlyConsultedUsableSourcesButNeverDeliverItAnew(SourceUsePurpose purpose) {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var problems = mock(ProblemRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(problems));
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .outcome(ResultOutcome.NOT_MET)
                .evidence(new JsonMapper()
                        .readTree("{\"citations\":[],\"search\":{\"consulted\":[\"scm.pull-request.diff\"]}}"))
                .build();
        stubProblems(problems, result.getId(), List.of());
        when(access.permitsAll(1, List.of(result.facts()), purpose)).thenReturn(Set.of(result.getId()));
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);

        // Every source it rests on is usable, so it is shown and may be reused; a new delivery needs citations.
        assertThat(authorization.permitsAll(1, List.of(result.facts()), purpose))
                .containsExactly(result.getId());
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldRejectAnInvalidExampleCitationDespiteValidRecordedKinds(SourceUsePurpose purpose) {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var problems = mock(ProblemRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(problems));
        var evidence = AdmittedResultFixtures.evidence("scm.pull-request.core");
        var damaged = new JsonMapper().convertValue(evidence.path("citations").path(0), ObjectNode.class);
        damaged.withObject("/verification").put("quoteSha256", "0".repeat(64));
        var json = new JsonMapper();
        var intact = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .outcome(ResultOutcome.NOT_MET)
                .evidence(evidence)
                .example(json.createObjectNode()
                        .set("citation", evidence.path("citations").path(0)))
                .recordedSourceKinds(new String[] {"scm.pull-request.core"})
                .build();
        var invalid = resultBuilder(intact)
                .id(UUID.randomUUID())
                .example(json.createObjectNode().set("citation", damaged))
                .recordedSourceKinds(new String[] {"scm.pull-request.core"})
                .build();
        stubProblems(problems, intact.getId(), List.of());
        stubProblems(problems, invalid.getId(), List.of());
        when(access.permitsAll(eq(1L), anyCollection(), eq(purpose))).thenAnswer(call -> ids(call.getArgument(1)));
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);

        // The recorded kinds name only usable sources, so a read that rests on them shows both results.
        assertThat(authorization.permitsAll(1, List.of(intact.facts(), invalid.facts()), purpose))
                .containsExactlyInAnyOrder(intact.getId(), invalid.getId());
        // A new delivery verifies each citation, the example's too, by rows and by values alike.
        assertThat(authorization.permitsForNewDelivery(1, List.of(intact), purpose))
                .containsExactly(intact.getId());
        assertThat(authorization.permitted(1, List.of(intact.delivery()), purpose))
                .containsExactly(intact.getId());
        assertThat(authorization.permitsForNewDelivery(1, List.of(invalid), purpose))
                .isEmpty();
        assertThat(authorization.permitted(1, List.of(invalid.delivery()), purpose))
                .isEmpty();
    }

    /**
     * Rows and their values take the same decision through the same proof: a row without an id is skipped, the first
     * row of an id decides it, a row whose sources are not all named is withheld, and the source checks come before the
     * two problem queries, which read the same ids in the same order.
     */
    @Test
    void shouldDecideValuesExactlyAsTheRowsTheyCameFrom() {
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var problems = mock(ProblemRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(problems));
        var json = new JsonMapper();
        var unsaved = Result.builder()
                .workspaceId(1)
                .outcome(ResultOutcome.NOT_MET)
                .evidence(AdmittedResultFixtures.evidence("scm.pull-request.core"))
                .build();
        var first = resultBuilder(unsaved).id(UUID.randomUUID()).build();
        // A later row of the same id that would be refused: it cites nothing.
        var duplicate = resultBuilder(first)
                .evidence(json.readTree("{\"citations\":[],\"openQuestions\":[]}"))
                .build();
        var unnamed = resultBuilder(first)
                .id(UUID.randomUUID())
                .evidence(json.readTree("{\"citations\":[{\"sourceKind\":7}]}"))
                .build();
        var others = List.of(
                resultBuilder(first).id(UUID.randomUUID()).build(),
                resultBuilder(first).id(UUID.randomUUID()).build());
        var problem = Problem.builder()
                .workspaceId(1)
                .resultId(first.getId())
                .citations(
                        AdmittedResultFixtures.evidence("scm.pull-request.core").path("citations"))
                .build();
        when(access.permitsAll(eq(1L), anyCollection(), eq(purpose))).thenAnswer(call -> ids(call.getArgument(1)));
        when(problems.findCitations(eq(1L), anyCollection()))
                .thenReturn(List.of(new ProblemRepository.Citations(first.getId(), problem.getCitations())));
        when(problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(eq(1L), anyCollection()))
                .thenReturn(List.of(problem));
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);
        var rows = new ArrayList<>(List.of(unsaved, first, duplicate, unnamed));
        rows.addAll(others);
        var expected = Stream.concat(Stream.of(first), others.stream())
                .map(Result::getId)
                .collect(Collectors.toSet());

        assertThat(authorization.permitsForNewDelivery(1, rows, purpose)).isEqualTo(expected);
        var byRows = queries(access, problems, purpose);
        clearInvocations(access, problems);
        assertThat(authorization.permitted(
                        1, rows.stream().map(Result::delivery).toList(), purpose))
                .isEqualTo(expected);
        var byValues = queries(access, problems, purpose);

        assertThat(byValues).isEqualTo(byRows);
        assertThat(byRows.getFirst()).isEmpty();
        assertThat(byRows.get(2))
                .doesNotHaveDuplicates()
                .contains(unnamed.getId())
                .doesNotContainNull();
    }

    /**
     * The ids that the history and live source checks, then the problem citations, then the full problem read were
     * given, in that order.
     */
    private static List<List<UUID>> queries(
            CitedSourceAccess access, ProblemRepository problems, SourceUsePurpose purpose) {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<ResultFacts>> history = ArgumentCaptor.forClass(Collection.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<ResultFacts>> checked = ArgumentCaptor.forClass(Collection.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<UUID>> cited = ArgumentCaptor.forClass(Collection.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<UUID>> read = ArgumentCaptor.forClass(Collection.class);
        var order = inOrder(access, problems);
        order.verify(access).permitsAllHistory(eq(1L), history.capture(), eq(purpose));
        order.verify(access).permitsAll(eq(1L), checked.capture(), eq(purpose));
        order.verify(problems).findCitations(eq(1L), cited.capture());
        order.verify(problems).findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(eq(1L), read.capture());
        order.verifyNoMoreInteractions();
        return List.of(
                history.getValue().stream().map(ResultFacts::id).toList(),
                checked.getValue().stream().map(ResultFacts::id).toList(),
                List.copyOf(cited.getValue()),
                List.copyOf(read.getValue()));
    }

    private static Set<UUID> ids(Collection<ResultFacts> facts) {
        return facts.stream().map(ResultFacts::id).collect(Collectors.toSet());
    }

    private static Problem problem(Result result, JsonNode citations) {
        return Problem.builder()
                .workspaceId(1)
                .resultId(result.getId())
                .citations(citations)
                .build();
    }

    /**
     * The problems of the result, as both the full read and the citations-only read return them. Lenient: a check that
     * is not a new delivery reads only the citations.
     */
    private static void stubProblems(ProblemRepository problems, UUID resultId, List<Problem> rows) {
        lenient()
                .when(problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(1, List.of(resultId)))
                .thenReturn(rows);
        lenient()
                .when(problems.findCitations(1, List.of(resultId)))
                .thenReturn(rows.stream()
                        .map(row -> new ProblemRepository.Citations(resultId, row.getCitations()))
                        .toList());
    }

    private static ResultEvidenceQueryService evidence(ProblemRepository problems) {
        return new ResultEvidenceQueryService(problems);
    }
}
