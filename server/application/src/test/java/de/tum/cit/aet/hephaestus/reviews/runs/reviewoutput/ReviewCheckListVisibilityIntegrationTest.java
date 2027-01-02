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
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewFeedbackCounts;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckMarkService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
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
    @FixtureSql.Rows
    private JdbcClient jdbc;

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
        var feedbackId = feedback(visible, true);
        feedback(hidden, false);
        feedback(foreign, false);
        jdbc.sql("""
            INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note,decided_at)
            VALUES(:id,:ws,:feedback,'WITHDRAW',:actor,'Withdraw this note.',:at)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedbackId)
                .param("actor", account)
                .param("at", Timestamp.from(at.plusSeconds(2)))
                .update();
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
            feedback(
                    data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, at.plusSeconds(index)),
                    false);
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
            feedback(check, false);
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
    void shouldReturnEachFeedbackStateCountInItsWireField() {
        var scenario = data.scenario();
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.parse("2026-01-01T00:00:00Z"));
        long ws = scenario.workspace().getId();
        when(evidenceAuthorization.permitsAll(eq(ws), anyCollection(), eq(SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)))
                .thenReturn(Set.of());
        Map.of(
                        FeedbackState.AWAITING_APPROVAL,
                        1,
                        FeedbackState.READY,
                        2,
                        FeedbackState.DELIVERED,
                        3,
                        FeedbackState.UNCONFIRMED,
                        4,
                        FeedbackState.WITHHELD,
                        5,
                        FeedbackState.REJECTED,
                        6,
                        FeedbackState.REPLACED,
                        7,
                        FeedbackState.FAILED,
                        8)
                .forEach((state, count) -> {
                    for (int index = 0; index < count; index++) feedback(check, state, false);
                });

        http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/checks")
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].feedback.ready")
                .isEqualTo(2)
                .jsonPath("$.content[0].feedback.delivered")
                .isEqualTo(3)
                .jsonPath("$.content[0].feedback.unconfirmed")
                .isEqualTo(4)
                .jsonPath("$.content[0].feedback.withheld")
                .isEqualTo(5)
                .jsonPath("$.content[0].feedback.rejected")
                .isEqualTo(6)
                .jsonPath("$.content[0].feedback.replaced")
                .isEqualTo(7)
                .jsonPath("$.content[0].feedback.failed")
                .isEqualTo(8);
    }

    private UUID feedback(ReviewCheck check, boolean duplicateBasis) {
        return feedback(check, FeedbackState.DELIVERED, duplicateBasis);
    }

    private UUID feedback(ReviewCheck check, FeedbackState state, boolean duplicateBasis) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at,stop_reason)
            VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK',:state,'Review this change.',:at,:delivered,:stop)
            """)
                .param("id", id)
                .param("ws", check.getWorkspaceId())
                .param("review", check.getReviewId())
                .param("item", check.getItemId())
                .param("developer", check.getAboutAccountId())
                .param("at", Timestamp.from(check.getRecordedAt()))
                .param("state", state.name())
                .param("delivered", state == FeedbackState.DELIVERED ? Timestamp.from(check.getRecordedAt()) : null)
                .param("stop", state == FeedbackState.WITHHELD ? "COMPOSER_WITHHELD" : null)
                .update();
        basis(check, id, null, 0);
        if (duplicateBasis) {
            var problem = findings.findSeen(check.getWorkspaceId(), List.of(check.getId()))
                    .getFirst();
            basis(check, id, problem.getProblemId(), 1);
        }
        return id;
    }

    private void basis(ReviewCheck check, UUID feedbackId, @Nullable UUID problemId, int ordinal) {
        jdbc.sql("""
            INSERT INTO text_source(id,workspace_id,feedback_id,check_id,problem_id,person_account_id,ordinal)
            VALUES(:id,:ws,:feedback,:check,:problem,:developer,:ordinal)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", check.getWorkspaceId())
                .param("feedback", feedbackId)
                .param("check", check.getId())
                .param("problem", problemId)
                .param("developer", check.getAboutAccountId())
                .param("ordinal", ordinal)
                .update();
    }
}
