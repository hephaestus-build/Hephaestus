package de.tum.cit.aet.hephaestus.evaluation.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpCallGrant;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.evaluation.cases.Expectations;
import de.tum.cit.aet.hephaestus.evaluation.cases.Expectations.Expectation;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.TrialViewDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.TryVersionDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.SaveCaseRequestDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TestItemDTO;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningEntries.Version;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCases;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory.Report;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowDrafts;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class TestCaseOperationsTest {
    private static final long WS = 3;
    private static final long ADMIN = 7;
    private static final UUID FIRST = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SECOND = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Version PRACTICE = new Version(
            51,
            5,
            "describe-what-and-why",
            LearningType.PRACTICE,
            LearningState.ACTIVE,
            2,
            true,
            "Description",
            "",
            null,
            null,
            null,
            null,
            null);

    private final CalibrationOperations calibration = mock(CalibrationOperations.class);
    private final WorkflowDrafts drafts = mock(WorkflowDrafts.class);
    private final CalibrationTrials trials = mock(CalibrationTrials.class);
    private final TrialHistory history = mock(TrialHistory.class);
    private final Expectations expectations = mock(Expectations.class);
    private final LearningEntries practices = mock(LearningEntries.class);
    private final StandingWorkspaceAccess access = mock(StandingWorkspaceAccess.class);
    private final SavedCases cases = mock(SavedCases.class);
    private final ReviewService reviews = mock(ReviewService.class);
    private final ItemTests work = mock(ItemTests.class);
    private final TestCaseLibrary library = new TestCaseLibrary(cases, work, expectations, practices, access);
    private final TestCaseOperations operations = new TestCaseOperations(
            calibration, work, reviews, drafts, trials, history, library, expectations, practices);

    @BeforeEach
    void setUp() {
        when(calibration.openable(eq(WS), any())).thenAnswer(call -> Set.copyOf(call.<Collection<UUID>>getArgument(1)));
        when(practices.versions(WS, Set.of(51L))).thenReturn(Map.of(51L, PRACTICE));
        when(expectations.ofCases(eq(WS), any()))
                .thenReturn(Map.of(
                        FIRST, List.of(expected(FIRST, CheckOutcome.MET)),
                        SECOND, List.of(expected(SECOND, CheckOutcome.MET))));
    }

    private void signIn() {
        var token = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(ADMIN))
                .jti(UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
        when(access.mayAdminister(WS, ADMIN)).thenReturn(true);
    }

    @AfterEach
    void clearCaller() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    private void grant(long workspace, McpScope scope) {
        var request = new MockHttpServletRequest();
        request.setAttribute(
                McpCallGrant.ATTRIBUTE,
                new McpCallGrant(workspace, UUID.randomUUID(), McpScope.withIncluded(Set.of(scope)), null));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    void shouldShowPrivateNotesOnlyToTheWebOwnerAndTheirWriteClient() {
        signIn();
        var saved = new SavedCaseDTO(
                FIRST,
                "42",
                ProviderReference.UNAVAILABLE,
                "v1",
                Instant.EPOCH,
                Instant.EPOCH.plusSeconds(60),
                List.of(),
                "Private answer",
                Instant.EPOCH);
        when(cases.list(any(), eq(WS), eq(null), eq(20))).thenReturn(new CursorPageDTO<>(List.of(saved), null));
        var web = library.listTestCases(WS, null, 20).content().getFirst();
        assertThat(web.note()).isEqualTo("Private answer");
        assertThat(web.noteWithheldReason()).isNull();
        grant(WS, McpScope.PRACTICES_READ);
        var read = library.listTestCases(WS, null, 20).content().getFirst();
        assertThat(read.note()).isNull();
        assertThat(read.noteEditedAt()).isNull();
        assertThat(read.noteWithheldReason()).contains("practices:write");
        assertThat(read.expectations()).isNotEmpty().isEqualTo(web.expectations());
        grant(WS, McpScope.PRACTICES_WRITE);
        assertThat(library.listTestCases(WS, null, 20).content()).containsExactly(web);
    }

    @Test
    void shouldRefuseAnotherWorkspacesGrantBeforeReadingTestCases() {
        signIn();
        grant(WS + 1, McpScope.PRACTICES_WRITE);
        assertThatThrownBy(() -> library.listTestCases(WS, null, 20)).isInstanceOf(IllegalArgumentException.class);
        verify(cases, never()).list(any(), anyLong(), any(), anyInt());
    }

    private void workflow(@Nullable String active, String version) {
        when(drafts.testBasis(WS, ADMIN, "review", version)).thenReturn(Map.of(5L, 51L));
        if (active != null && !active.equals(version))
            when(drafts.testBasis(WS, ADMIN, "review", active)).thenReturn(Map.of(5L, 51L));
        when(drafts.read(WS, ADMIN, "review", version, false))
                .thenReturn(new WorkflowDrafts.State(
                        active,
                        "2",
                        1,
                        1,
                        Map.of("describe-what-and-why", "51"),
                        JSON.createObjectNode(),
                        version,
                        Map.of(),
                        null,
                        List.of(),
                        null,
                        null,
                        List.of()));
    }

    private static Expectation expected(UUID id, @Nullable CheckOutcome outcome) {
        return new Expectation(
                new Expectations.Key(id, 5, null, null), 51, outcome, "why", "person", 1, ADMIN, Instant.EPOCH);
    }

    private static Report test(UUID id, String version, String outcome, List<String> limits) {
        var experiment = JSON.createObjectNode().put("practiceVersion", "51");
        return new Report(
                UUID.randomUUID(),
                UUID.randomUUID(),
                id,
                Instant.EPOCH,
                "review",
                version,
                "d",
                experiment,
                "COMPLETED",
                Map.of("51/null/null", outcome),
                Map.of("51/null/null", "The description names the cup."),
                List.of(),
                limits,
                null);
    }

    private static CalibrationDTO.RunTestsDTO run(UUID key, UUID... cases) {
        return new CalibrationDTO.RunTestsDTO("review", "2", "1", List.of(cases), null, key);
    }

    private List<TryVersionDTO> started(int count) {
        var started = ArgumentCaptor.forClass(TryVersionDTO.class);
        verify(calibration, times(count)).experiment(eq(WS), eq(ADMIN), started.capture(), any());
        return started.getAllValues();
    }

    @Test
    void shouldTestTheVersionInUseOnlyWhereItHasNoCompleteTest() {
        workflow("1", "2");
        when(history.newest(WS, ADMIN, List.of(FIRST, SECOND), "review", List.of("1")))
                .thenReturn(
                        List.of(test(FIRST, "1", "MET", List.of()), test(SECOND, "1", "MET", List.of("INCOMPLETE"))));

        operations.runTests(WS, ADMIN, run(UUID.randomUUID(), FIRST, SECOND));

        assertThat(started(3))
                .extracting(TryVersionDTO::caseId, TryVersionDTO::version, TryVersionDTO::mode)
                .containsExactly(tuple(FIRST, "2", "full"), tuple(SECOND, "2", "full"), tuple(SECOND, "1", "full"));
    }

    @Test
    void shouldUseTheWordsEachWorkflowVersionNames() {
        workflow("1", "2");
        when(drafts.testBasis(WS, ADMIN, "review", "1")).thenReturn(Map.of(5L, 50L));

        operations.runTests(WS, ADMIN, run(UUID.randomUUID(), FIRST));

        assertThat(started(2))
                .extracting(TryVersionDTO::version, TryVersionDTO::practiceVersion)
                .containsExactly(tuple("2", "51"), tuple("1", "50"));
    }

    @Test
    void shouldCompareWithTheNamedVersionEvenWhenAnotherIsInUse() {
        workflow("1", "2");
        when(drafts.testBasis(WS, ADMIN, "review", "3")).thenReturn(Map.of(5L, 51L));

        operations.runTests(
                WS, ADMIN, new CalibrationDTO.RunTestsDTO("review", "2", "3", List.of(FIRST), null, UUID.randomUUID()));

        assertThat(started(2)).extracting(TryVersionDTO::version).containsExactly("2", "3");
    }

    @Test
    void shouldRefuseToCompareAVersionWithItselfBeforeStarting() {
        workflow("1", "2");
        var request = new CalibrationDTO.RunTestsDTO("review", "2", "2", List.of(FIRST), null, UUID.randomUUID());

        assertThatThrownBy(() -> operations.runTests(WS, ADMIN, request)).isInstanceOf(InvalidInputException.class);
        verify(calibration, never()).experiment(anyLong(), anyLong(), any(), any());
    }

    @Test
    void shouldEstimateBothSavedTestsWithoutStartingEitherOrTreatingUnknownAsFree() {
        workflow("1", "2");
        when(trials.estimate(eq(WS), eq(ADMIN), eq(FIRST), eq(51L), any()))
                .thenReturn(Optional.of(BigDecimal.ONE))
                .thenReturn(Optional.empty());

        var estimate = operations.estimate(WS, ADMIN, run(UUID.randomUUID(), FIRST));

        assertThat(estimate.tests()).isEqualTo(2);
        assertThat(estimate.costUsd()).isNull();
        verify(calibration, never()).experiment(anyLong(), anyLong(), any(), any());
    }

    @Test
    void shouldPlanAndStartALiveItemWithoutSavingACase() {
        workflow("1", "2");
        var item = new TestItemDTO(PRACTICE.key(), "49", null);
        var body = new CalibrationDTO.RunTestsDTO("review", "2", null, List.of(), item, UUID.randomUUID());
        var workflow = new ReviewRequest.TestWorkflow("review", 2);
        var request = ReviewRequest.builder().testWorkflow(workflow).build();
        var id = UUID.randomUUID();
        when(work.itemTest(eq(WS), eq(ADMIN), eq(item), any(), eq(workflow), eq(51L)))
                .thenReturn(request);
        when(reviews.estimateTest(request)).thenReturn(Optional.of(BigDecimal.TEN));
        when(reviews.request(request)).thenReturn(id);

        assertThat(body.isOneSource()).isTrue();
        assertThat(new CalibrationDTO.RunTestsDTO("review", "2", null, List.of(FIRST), item, UUID.randomUUID())
                        .isOneSource())
                .isFalse();
        assertThat(operations.estimate(WS, ADMIN, body).costUsd()).isEqualByComparingTo(BigDecimal.TEN);
        verify(reviews, never()).request(any());
        assertThat(operations.runTests(WS, ADMIN, body).itemTests())
                .containsExactly(new CalibrationDTO.ItemTestDTO("2", id));
        verify(work, never()).saveCase(anyLong(), any());
        verify(trials, never()).pin(anyLong(), anyLong(), any());
    }

    @Test
    void shouldStartTheSameTestsWhenTheSameKeyComesAgain() {
        workflow("1", "2");
        var key = UUID.randomUUID();

        operations.runTests(WS, ADMIN, run(key, FIRST));
        operations.runTests(WS, ADMIN, run(key, FIRST));

        var keys = started(4).stream().map(TryVersionDTO::requestKey).toList();
        assertThat(keys.subList(0, 2)).doesNotHaveDuplicates().isEqualTo(keys.subList(2, 4));
    }

    @Test
    void shouldNotTestAPracticeThatTheCaseHasNoExpectationFor() {
        workflow("1", "2");
        when(expectations.ofCases(eq(WS), any())).thenReturn(Map.of());

        var report = operations.runTests(WS, ADMIN, run(UUID.randomUUID(), FIRST));

        verify(calibration, never()).experiment(anyLong(), anyLong(), any(), any());
        assertThat(report.rows()).isEmpty();
    }

    @Test
    void shouldLeaveOutACaseThatThisAdminCannotOpen() {
        workflow("1", "2");
        when(trials.pin(WS, ADMIN, SECOND)).thenThrow(new EntityNotFoundException("We could not find this test case."));

        var report = operations.runTests(WS, ADMIN, run(UUID.randomUUID(), FIRST, SECOND));

        assertThat(started(2)).extracting(TryVersionDTO::caseId).containsOnly(FIRST);
        assertThat(report.rows()).extracting(CalibrationDTO.TestRowDTO::caseId).containsOnly(FIRST);
        assertThat(report.refused()).isEmpty();
    }

    @Test
    void shouldRefuseTheRunWhenThisAdminCanOpenNoneOfItsCases() {
        workflow("1", "2");
        when(trials.pin(WS, ADMIN, FIRST)).thenThrow(new EntityNotFoundException("We could not find this test case."));

        assertThatThrownBy(() -> operations.runTests(WS, ADMIN, run(UUID.randomUUID(), FIRST)))
                .isInstanceOf(EntityNotFoundException.class);
        verify(calibration, never()).experiment(anyLong(), anyLong(), any(), any());
    }

    /** The saved copy is still there, and the tool no longer shows the work to this admin. */
    @Test
    void shouldStartNoTestOnWorkThatThisAdminCannotOpenAnyMoreAndSayWhy() {
        workflow("1", "2");
        doReturn(Set.of(SECOND)).when(calibration).openable(eq(WS), any());

        var report = operations.runTests(
                WS,
                ADMIN,
                new CalibrationDTO.RunTestsDTO("review", "2", null, List.of(FIRST, SECOND), null, UUID.randomUUID()));

        assertThat(started(1)).extracting(TryVersionDTO::caseId).containsExactly(SECOND);
        assertThat(report.refused()).singleElement().satisfies(refusal -> {
            assertThat(refusal.caseId()).isEqualTo(FIRST);
            assertThat(refusal.reason()).contains("can't open this work");
        });
    }

    @Test
    void shouldShowTheOutcomeWithoutItsSummaryToAnAdminWhoCannotOpenTheWorkAnyMore() {
        workflow("1", "2");
        when(history.newest(WS, ADMIN, List.of(FIRST, SECOND), "review", List.of("2", "1")))
                .thenReturn(List.of(
                        test(FIRST, "1", "MET", List.of()),
                        test(FIRST, "2", "NOT_MET", List.of()),
                        test(SECOND, "2", "MET", List.of())));
        doReturn(Set.of(SECOND)).when(calibration).openable(eq(WS), any());

        var report = operations.testReport(
                WS, ADMIN, new CalibrationDTO.TestReportRequestDTO("review", "2", "1", List.of(FIRST, SECOND)));

        var closed = report.rows().getFirst();
        assertThat(closed.reading()).isEqualTo(TestReading.NOW_WRONG);
        assertThat(List.of(Objects.requireNonNull(closed.comparison()), Objects.requireNonNull(closed.tested())))
                .extracting(CalibrationDTO.TestSideDTO::outcome, CalibrationDTO.TestSideDTO::summary)
                .containsExactly(tuple("MET", null), tuple("NOT_MET", null));
        assertThat(Objects.requireNonNull(report.rows().getLast().tested()).summary())
                .isEqualTo("The description names the cup.");
    }

    @Test
    void shouldRefuseAnExpectedAnswerForWorkThatThisAdminCannotOpenAnyMore() {
        doThrow(new EntityNotFoundException("We could not find this test case."))
                .when(calibration)
                .requireOpen(WS, FIRST);

        assertThatThrownBy(() -> operations.setExpectation(
                        WS,
                        ADMIN,
                        FIRST,
                        new CalibrationDTO.ExpectationRequestDTO("51", null, CheckOutcome.MET, "why", 0)))
                .isInstanceOf(EntityNotFoundException.class);
        verify(expectations, never()).write(anyLong(), anyLong(), any(), any());
    }

    @Test
    void shouldNameATestThatDidNotStartAndStillStartTheOthers() {
        workflow("1", "2");
        when(calibration.experiment(eq(WS), eq(ADMIN), any(), any()))
                .thenThrow(new EntityNotFoundException("We could not find this version."))
                .thenReturn(mock(TrialViewDTO.class));

        var report = operations.runTests(
                WS,
                ADMIN,
                new CalibrationDTO.RunTestsDTO("review", "2", null, List.of(FIRST, SECOND), null, UUID.randomUUID()));

        started(2);
        assertThat(report.refused()).singleElement().satisfies(refusal -> {
            assertThat(refusal.caseId()).isEqualTo(FIRST);
            assertThat(refusal.practice()).isEqualTo("describe-what-and-why");
            assertThat(refusal.reason()).isEqualTo("The test did not start.");
        });
    }

    @Test
    void shouldReadNowWrongAndStillRightAgainstTheVersionInUse() {
        workflow("1", "2");
        when(history.newest(WS, ADMIN, List.of(FIRST, SECOND), "review", List.of("2", "1")))
                .thenReturn(List.of(
                        test(FIRST, "1", "MET", List.of()),
                        test(FIRST, "2", "NOT_MET", List.of()),
                        test(SECOND, "1", "MET", List.of()),
                        test(SECOND, "2", "MET", List.of())));

        var report = operations.testReport(
                WS, ADMIN, new CalibrationDTO.TestReportRequestDTO("review", "2", "1", List.of(FIRST, SECOND)));

        assertThat(report.rows())
                .extracting(CalibrationDTO.TestRowDTO::reading)
                .containsExactly(TestReading.NOW_WRONG, TestReading.STILL_RIGHT);
        assertThat(report.rows().getFirst().comparison()).isNotNull();
    }

    @Test
    void shouldReadTheVersionInUseAsRightOrWrongWithoutAnotherSide() {
        workflow("2", "2");
        when(history.newest(WS, ADMIN, List.of(FIRST, SECOND), "review", List.of("2")))
                .thenReturn(List.of(test(FIRST, "2", "MET", List.of()), test(SECOND, "2", "NOT_MET", List.of())));

        var report = operations.testReport(
                WS, ADMIN, new CalibrationDTO.TestReportRequestDTO("review", "2", null, List.of(FIRST, SECOND)));

        assertThat(report.rows())
                .extracting(CalibrationDTO.TestRowDTO::reading)
                .containsExactly(TestReading.RIGHT, TestReading.WRONG);
        assertThat(report.rows()).allSatisfy(row -> assertThat(row.comparison()).isNull());
    }

    @Test
    void shouldAnswerLikeAnUnknownVersionWhenThisWorkspaceDoesNotHaveTheVersion() {
        signIn();
        var save = new SaveCaseRequestDTO(new SaveCaseRequestDTO.CaseSourceDTO("tests", "9", "99", null), null);
        var answer = new CalibrationDTO.ExpectationRequestDTO("99", null, CheckOutcome.MET, "why", 0);

        assertThatThrownBy(() -> library.saveTestCase(WS, save)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> operations.setExpectation(WS, ADMIN, FIRST, answer))
                .isInstanceOf(EntityNotFoundException.class);
        verify(expectations, never()).write(anyLong(), anyLong(), any(), any());
    }

    @Test
    void shouldRefuseAnExpectedAnswerWhenNoTestOfTheCaseJudgedThatContribution() {
        var body = new CalibrationDTO.ExpectationRequestDTO(
                "51", new CalibrationDTO.AboutDTO("99", "AUTHOR"), CheckOutcome.MET, "why", 0);
        when(expectations.write(anyLong(), anyLong(), any(), any())).thenReturn(new Expectations.Written(false, null));

        assertThatThrownBy(() -> operations.setExpectation(WS, ADMIN, FIRST, body))
                .isInstanceOf(EntityNotFoundException.class);
        when(history.tested(WS, FIRST, 5, 99, "AUTHOR")).thenReturn(true);
        operations.setExpectation(WS, ADMIN, FIRST, body);

        verify(expectations, times(1))
                .write(
                        WS,
                        ADMIN,
                        new Expectations.Key(FIRST, 5, 99L, "AUTHOR"),
                        new Expectations.Answer(51, CheckOutcome.MET, "why", 0));
    }

    @Test
    void shouldReadATestThatDidNotFinishAsIncomplete() {
        workflow("2", "2");
        when(history.newest(WS, ADMIN, List.of(FIRST), "review", List.of("2")))
                .thenReturn(List.of(test(FIRST, "2", "MET", List.of("INCOMPLETE"))));

        var report = operations.testReport(
                WS, ADMIN, new CalibrationDTO.TestReportRequestDTO("review", "2", null, List.of(FIRST)));

        assertThat(report.rows())
                .extracting(CalibrationDTO.TestRowDTO::reading)
                .containsExactly(TestReading.INCOMPLETE);
    }
}
