package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.ReviewCheckListRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewFeedbackCounts;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckMarkService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

class ReviewCheckListVisibilityIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewCheckQueryService checks;

    @Autowired
    private CheckMarkService marks;

    @Autowired
    private FindingRepository findings;

    @Autowired
    private ReviewCheckListRepository listRows;

    @Autowired
    private ReviewFeedbackCounts feedbackCounts;

    @Autowired
    private WebTestClient http;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private SqlReadMeasurement reads;

    @MockitoBean
    private EvidenceAuthorization evidenceAuthorization;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldKeepEvidenceDecisionsMarksAndDistinctFeedbackCountsOnEachCheck() {
        var scenario = data.scenario();
        long ws = scenario.workspace().getId();
        long account = Objects.requireNonNull(scenario.account().getId());
        var at = Instant.parse("2026-01-01T00:00:00Z");
        var visible = data.operationalCheck(scenario, CheckOutcome.NOT_MET, at);
        var hidden = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, at.plusSeconds(1));
        var foreign = data.operationalCheck(data.scenario(), CheckOutcome.NOT_MET, at);
        data.mark(foreign, CheckMarkKind.ACCEPTED, Objects.requireNonNull(foreign.getAboutAccountId()));
        var retired = data.mark(visible, CheckMarkKind.INCORRECT, account);
        marks.remove(ws, visible.getId(), retired.getId(), account, "Corrected the review decision");
        data.mark(visible, CheckMarkKind.ACCEPTED, account);
        for (var commented : List.of(visible, hidden, foreign)) comment(commented);
        when(evidenceAuthorization.permitsAll(eq(ws), anyCollection(), eq(SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)))
                .thenReturn(Set.of(visible.getId(), foreign.getId()));

        var read = reads.measure(() -> checks.list(ws, CheckQueryFilter.ALL, CheckSort.OLDEST, PageRequest.of(0, 25)));
        var page = read.value();

        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).hasSize(2);
        var shown = page.getContent().getFirst();
        assertThat(shown.id()).isEqualTo(visible.getId());
        assertThat(shown.summary()).isEqualTo("Recorded check");
        assertThat(shown.problems()).singleElement().satisfies(problem -> {
            assertThat(problem.summary()).isEqualTo("A recorded problem");
            assertThat(problem.id())
                    .isEqualTo(findings.findSeen(ws, List.of(visible.getId()))
                            .getFirst()
                            .getProblemId());
        });
        assertThat(shown.problemCount()).isEqualTo(1);
        assertThat(shown.acceptedAt()).isEqualTo(at);
        assertThat(shown.markedIncorrectAt()).isNull();
        assertThat(shown.feedback().delivered()).isEqualTo(1);
        assertThat(shown.feedback().ready()).isZero();
        var withheld = page.getContent().getLast();
        assertThat(withheld.id()).isEqualTo(hidden.getId());
        assertThat(withheld.summary()).isNull();
        assertThat(withheld.problems()).isEmpty();
        assertThat(withheld.problemCount()).isEqualTo(1);
        assertThat(withheld.acceptedAt()).isNull();
        assertThat(withheld.feedback().delivered()).isEqualTo(1);
        assertThat(listRows.problemSummaries(ws, Set.of(foreign.getId()))).isEmpty();
        assertThat(listRows.problemCounts(ws, Set.of(foreign.getId()))).isEmpty();
        assertThat(feedbackCounts.byCheck(ws, Set.of(foreign.getId()))).isEmpty();
        assertThat(listRows.markTimes(ws, Set.of(foreign.getId()))).isEmpty();
        assertThat(plans.fullScans(read.sql())).isEmpty();
    }

    @Test
    void shouldKeepVisibleResultReadsBoundedAsThePageGrows() {
        var scenario = data.scenario();
        long ws = scenario.workspace().getId();
        var at = Instant.parse("2026-01-01T00:00:00Z");
        for (int index = 0; index < 2; index++) {
            comment(data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, at.plusSeconds(index)));
        }
        when(evidenceAuthorization.permitsAll(eq(ws), anyCollection(), eq(SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)))
                .thenAnswer(invocation -> {
                    Collection<CheckFacts> rows = invocation.getArgument(1);
                    return rows.stream().map(CheckFacts::id).collect(Collectors.toSet());
                });
        var small = reads.measure(() -> checks.list(ws, CheckQueryFilter.ALL, CheckSort.NEWEST, PageRequest.of(0, 32)));
        for (int index = 2; index < 8; index++) {
            var work = data.onOtherWork(scenario);
            var developer = data.member(ws);
            var check = data.operationalCheck(
                    new ReviewIntegrationData.Scenario(work.workspace(), developer, work.practice(), work.item()),
                    CheckOutcome.NOT_MET,
                    at.plusSeconds(index));
            comment(check);
        }

        var larger =
                reads.measure(() -> checks.list(ws, CheckQueryFilter.ALL, CheckSort.NEWEST, PageRequest.of(0, 32)));

        assertThat(small.value().getContent()).hasSize(2);
        assertThat(larger.value().getContent()).hasSize(8).allSatisfy(row -> {
            assertThat(row.summary()).isEqualTo("Recorded check");
            assertThat(row.problems())
                    .singleElement()
                    .satisfies(problem -> assertThat(problem.summary()).isEqualTo("A recorded problem"));
            assertThat(row.feedback().delivered()).isEqualTo(1);
        });
        assertThat(larger.cost().statements())
                .as("small=%s, larger=%s", small.cost(), larger.cost())
                .isEqualTo(small.cost().statements())
                .isLessThanOrEqualTo(15);
        assertThat(plans.fullScans(small.sql())).isEmpty();
        assertThat(plans.fullScans(larger.sql())).isEmpty();
    }

    @Test
    void shouldReturnTheCountOfCommentsInItsWireField() {
        var scenario = data.scenario();
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.parse("2026-01-01T00:00:00Z"));
        long ws = scenario.workspace().getId();
        when(evidenceAuthorization.permitsAll(eq(ws), anyCollection(), eq(SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)))
                .thenReturn(Set.of());
        comment(check);

        http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/checks")
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].feedback.delivered")
                .isEqualTo(1);
    }

    /** A comment on the work about the problem of the check. */
    private void comment(ReviewCheck check) {
        data.commentAt(check, check.getRecordedAt());
    }
}
