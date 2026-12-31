package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReasonCountDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFeedbackSort;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class FeedbackListReadCostIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final FeedbackQueryFilter ALL =
            new FeedbackQueryFilter(null, null, null, null, null, null, null, null, null, null, null, null, null, null);

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackReadService feedback;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private PracticeGroupRepository groups;

    private ReviewIntegrationData.Scenario scenario;
    private final List<UUID> ids = new ArrayList<>();
    private UUID foreignId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        var account = Objects.requireNonNull(scenario.account().getId());
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                account.toString(), new String[0], "feedback-read-cost-token"));
        ids.add(recordedFeedback(scenario, 0));
        ids.add(recordedFeedback(scenario, 1));
        foreignId = recordedFeedback(data.scenario(), 99);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldKeepTheKindAndLocationOfRemovedWorkAcrossPages() {
        long workspaceId = scenario.workspace().getId();
        assertThat(jdbc.sql("""
                SELECT item_end(:ws,item_id,CAST(:at AS timestamptz)) FROM (SELECT DISTINCT item_id FROM feedback WHERE workspace_id=:ws) shown
                """)
                        .param("at", Timestamp.from(AT.plusSeconds(60)))
                        .param("ws", workspaceId)
                        .query(Boolean.class)
                        .list())
                .isNotEmpty()
                .containsOnly(true);
        var filter = new FeedbackQueryFilter(
                null,
                null,
                "scm.pull_request",
                null,
                null,
                null,
                null,
                FeedbackLocation.GITHUB,
                null,
                null,
                null,
                null,
                null,
                null);
        var first = feedback.list(workspaceId, filter, PageRequest.of(0, 1), QuoteAccess.CLOSED);
        assertThat(first.getTotalElements()).isEqualTo(2);
        assertThat(first.getContent()).extracting(ReviewFeedbackDTO::id).containsExactly(ids.getLast());
        assertThat(feedback.list(workspaceId, filter, PageRequest.of(1, 1), QuoteAccess.CLOSED)
                        .getContent())
                .extracting(ReviewFeedbackDTO::id)
                .containsExactly(ids.getFirst());
    }

    @Test
    void shouldListFeedbackWithNoItemOnlyOutsideTheItemKindFilter() {
        long workspaceId = scenario.workspace().getId();
        var pageId = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body,created_at,delivered_at)
            SELECT :id,workspace_id,review_id,person_account_id,'PRACTICE_PAGE',state,body,created_at,delivered_at
            FROM feedback WHERE workspace_id=:ws AND id=:source
            """)
                .param("id", pageId)
                .param("ws", workspaceId)
                .param("source", ids.getFirst())
                .update();
        var filter = new FeedbackQueryFilter(
                null, null, "scm.pull_request", null, null, null, null, null, null, null, null, null, null, null);
        assertThat(feedback.list(workspaceId, ALL, PageRequest.of(0, 10), QuoteAccess.CLOSED)
                        .getContent())
                .extracting(ReviewFeedbackDTO::id)
                .contains(pageId);
        assertThat(feedback.list(workspaceId, filter, PageRequest.of(0, 10), QuoteAccess.CLOSED)
                        .getContent())
                .extracting(ReviewFeedbackDTO::id)
                .containsExactly(ids.getLast(), ids.getFirst());
    }

    @Test
    void shouldKeepOperatorFeedbackListReadsBoundedAsThePageGrows() {
        var small = reads.measure(
                () -> feedback.list(scenario.workspace().getId(), ALL, PageRequest.of(0, 32), QuoteAccess.CLOSED));
        assertThat(small.value().getContent())
                .extracting(ReviewFeedbackDTO::id)
                .containsExactlyInAnyOrderElementsOf(ids);
        growPage();

        var larger = reads.measure(
                () -> feedback.list(scenario.workspace().getId(), ALL, PageRequest.of(0, 32), QuoteAccess.CLOSED));

        assertThat(larger.value().getContent())
                .extracting(ReviewFeedbackDTO::id)
                .containsExactlyInAnyOrderElementsOf(ids)
                .doesNotContain(foreignId);
        assertThat(larger.value().getContent())
                .containsAll(small.value().getContent())
                .allSatisfy(row -> {
                    assertThat(row.resultCount()).isEqualTo(1);
                    assertThat(row.bodyPreview()).isNull();
                    assertThat(row.textHidden()).isTrue();
                    assertThat(row.withdrawn()).isFalse();
                });
        assertThat(larger.cost().statements())
                .as("small=%s, larger=%s", small.cost(), larger.cost())
                .isEqualTo(small.cost().statements());
        assertThat(plans.fullScans(small.sql())).isEmpty();
        assertThat(plans.fullScans(larger.sql())).isEmpty();
    }

    @Test
    void shouldKeepOperatorFeedbackRequestCostBoundedAsThePageGrows() {
        var path = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/feedback?size=32";
        var small = requests.measure(
                http,
                client -> client.get()
                        .uri(path)
                        .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content.length()")
                        .isEqualTo(2));
        growPage();

        var larger = requests.measure(
                http,
                client -> client.get()
                        .uri(path)
                        .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content.length()")
                        .isEqualTo(8)
                        .jsonPath("$.content[?(@.id=='" + foreignId + "')]")
                        .isEmpty());

        assertThat(larger.statements())
                .as("small=%s, larger=%s", small.statements(), larger.statements())
                .isEqualTo(small.statements());
        assertThat(plans.fullScans(small.sql())).isEmpty();
        assertThat(plans.fullScans(larger.sql())).isEmpty();
    }

    @Test
    void shouldKeepTheRowsAndPagesOfAPracticeFilterWhenTheTitleChanges() {
        long workspaceId = scenario.workspace().getId();
        var practice = groupedPractice();
        var onPractice =
                new ReviewIntegrationData.Scenario(scenario.workspace(), scenario.account(), practice, scenario.item());
        var oldest = recordedFeedback(onPractice, 10);
        var middle = recordedFeedback(onPractice, 11);
        recordedFeedback(scenario, 12);
        var newest = recordedFeedback(onPractice, 13);
        versions.append(practice, DefinitionTestFixtures.definition("Another title", "Other criteria."), null);

        for (var filter : List.of(
                filter("filtered", null, ReviewFeedbackSort.NEWEST),
                filter(null, "filtered-group", ReviewFeedbackSort.NEWEST),
                filter("filtered", "filtered-group", ReviewFeedbackSort.NEWEST))) {
            var first = feedback.list(workspaceId, filter, PageRequest.of(0, 2), QuoteAccess.CLOSED);
            assertThat(first.getContent()).extracting(ReviewFeedbackDTO::id).containsExactly(newest, middle);
            assertThat(first.getTotalElements()).isEqualTo(3);
            assertThat(feedback.list(workspaceId, filter, PageRequest.of(1, 2), QuoteAccess.CLOSED)
                            .getContent())
                    .extracting(ReviewFeedbackDTO::id)
                    .containsExactly(oldest);
            assertThat(feedback.count(workspaceId, filter)).isEqualTo(3);
            assertThat(feedback.locations(workspaceId, filter))
                    .extracting(ReasonCountDTO::count)
                    .containsExactly(3);
        }
        assertThat(feedback.list(
                                workspaceId,
                                filter("filtered", null, ReviewFeedbackSort.OLDEST),
                                PageRequest.of(0, 2),
                                QuoteAccess.CLOSED)
                        .getContent())
                .extracting(ReviewFeedbackDTO::id)
                .containsExactly(oldest, middle);
        for (var none : List.of(
                filter("unknown", null, ReviewFeedbackSort.NEWEST),
                filter(scenario.practice().getSlug(), "filtered-group", ReviewFeedbackSort.NEWEST))) {
            assertThat(feedback.list(workspaceId, none, PageRequest.of(0, 2), QuoteAccess.CLOSED)
                            .getTotalElements())
                    .isZero();
            assertThat(feedback.locations(workspaceId, none)).isEmpty();
        }
    }

    @Test
    void shouldReadAFilteredPageOfFiftyWithTheStatementsOfAPageOfOne() {
        long workspaceId = scenario.workspace().getId();
        var onPractice = new ReviewIntegrationData.Scenario(
                scenario.workspace(), scenario.account(), groupedPractice(), scenario.item());
        var filter = filter("filtered", null, ReviewFeedbackSort.NEWEST);
        recordedFeedback(onPractice, 10);
        var one = reads.measure(() -> feedback.list(workspaceId, filter, PageRequest.of(0, 64), QuoteAccess.CLOSED));
        for (int index = 11; index < 60; index++) recordedFeedback(onPractice, index);

        var fifty = reads.measure(() -> feedback.list(workspaceId, filter, PageRequest.of(0, 64), QuoteAccess.CLOSED));

        assertThat(one.value().getContent()).hasSize(1);
        assertThat(fifty.value().getContent()).hasSize(50);
        assertThat(fifty.cost().statements())
                .as("one=%s, fifty=%s", one.cost(), fifty.cost())
                .isEqualTo(one.cost().statements());
        assertThat(plans.fullScans(fifty.sql())).isEmpty();
    }

    private Practice groupedPractice() {
        var group = new PracticeGroup();
        group.setWorkspaceId(scenario.workspace().getId());
        group.setSlug("filtered-group");
        group.setName("Filtered group");
        return versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "filtered",
                scenario.item().getKind(),
                DefinitionTestFixtures.definition(),
                groups.saveAndFlush(group).getId(),
                0,
                null));
    }

    private static FeedbackQueryFilter filter(
            @Nullable String practice, @Nullable String group, ReviewFeedbackSort sort) {
        return new FeedbackQueryFilter(
                null, null, null, practice, group, null, null, null, null, null, null, sort, null, null);
    }

    private void growPage() {
        for (int index = 2; index < 8; index++) ids.add(recordedFeedback(scenario, index));
    }

    /**
     * Only feedback that rests on migrated history that staff read carries the earlier-reviews label. Feedback without a
     * basis counts no result and shows no text, and it costs the list no other read.
     */
    @Test
    void shouldLabelMigratedSupportAndReadAnEmptyBasisWithTheSameStatements() {
        long workspaceId = scenario.workspace().getId();
        var migrated = ids.getFirst();
        migrate(basisResult(migrated));
        var personal =
                recordedFeedback(data.result(data.onOtherWork(scenario), ResultOutcome.NOT_MET, AT.plusSeconds(40)));
        migrate(basisResult(personal));
        var before = reads.measure(() -> feedback.list(workspaceId, ALL, PageRequest.of(0, 32), QuoteAccess.CLOSED));
        var unbound = feedbackOn(data.result(data.onOtherWork(scenario), ResultOutcome.NOT_MET, AT.plusSeconds(50)));

        var after = reads.measure(() -> feedback.list(workspaceId, ALL, PageRequest.of(0, 32), QuoteAccess.CLOSED));

        for (var page : List.of(before.value(), after.value())) {
            assertThat(row(page, migrated).unverifiedHistory()).isTrue();
            assertThat(row(page, ids.getLast()).unverifiedHistory()).isFalse();
            assertThat(row(page, personal).resultCount()).isZero();
            assertThat(row(page, personal).unverifiedHistory()).isFalse();
        }
        assertThat(row(after.value(), unbound)).satisfies(row -> {
            assertThat(row.resultCount()).isZero();
            assertThat(row.unverifiedHistory()).isFalse();
            assertThat(row.bodyPreview()).isNull();
            assertThat(row.textHidden()).isTrue();
        });
        assertThat(after.cost().statements())
                .as("before=%s, after=%s", before.cost(), after.cost())
                .isEqualTo(before.cost().statements());
    }

    private UUID basisResult(UUID feedbackId) {
        return jdbc.sql("SELECT result_id FROM text_source WHERE feedback_id = :feedback")
                .param("feedback", feedbackId)
                .query(UUID.class)
                .single();
    }

    /** Only migration writes migrated history; the fixture rewrites the result with the guards off for one transaction. */
    private void migrate(UUID resultId) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.sql("SET LOCAL session_replication_role = replica").update();
            jdbc.sql("UPDATE result SET evidence_version = 0 WHERE id = :id")
                    .param("id", resultId)
                    .update();
        });
    }

    @Test
    void shouldKeepTotalsOnAnEmptyPage() {
        var page = feedback.list(scenario.workspace().getId(), ALL, PageRequest.of(99, 2), QuoteAccess.CLOSED);

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getNumber()).isEqualTo(99);
    }

    @Test
    void shouldReflectWithdrawalAndLaterRestoration() {
        for (var id : ids) decision(id, "WITHDRAW", AT.plusSeconds(10));
        decision(ids.getLast(), "RESTORE", AT.plusSeconds(11));

        var page = feedback.list(scenario.workspace().getId(), ALL, PageRequest.of(0, 32), QuoteAccess.CLOSED);

        assertThat(row(page, ids.getFirst()).withdrawn()).isTrue();
        assertThat(row(page, ids.getLast()).withdrawn()).isFalse();
    }

    private void decision(UUID id, String action, Instant at) {
        jdbc.sql("""
            INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note,decided_at)
            VALUES(:id,:ws,:feedback,:action,:actor,'Recorded visibility decision.',:at)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", scenario.workspace().getId())
                .param("feedback", id)
                .param("action", action)
                .param("actor", scenario.account().getId())
                .param("at", Timestamp.from(at))
                .update();
    }

    private static ReviewFeedbackDTO row(Page<ReviewFeedbackDTO> page, UUID id) {
        return page.getContent().stream()
                .filter(row -> row.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private UUID recordedFeedback(ReviewIntegrationData.Scenario owner, int index) {
        return recordedFeedback(
                data.operationalResult(data.onOtherWork(owner), ResultOutcome.NOT_MET, AT.plusSeconds(index)));
    }

    private UUID recordedFeedback(Result result) {
        var id = feedbackOn(result);
        jdbc.sql("""
            INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
            VALUES(:id,:ws,:feedback,:result,:developer,0)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", result.getWorkspaceId())
                .param("feedback", id)
                .param("result", result.getId())
                .param("developer", result.getAboutAccountId())
                .update();
        return id;
    }

    private UUID feedbackOn(Result result) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,item_tool,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(:id,:ws,:review,:item,'scm.pull_request','GITHUB',:developer,'ON_WORK','DELIVERED','Recorded feedback.',:at,:at)
            """)
                .param("id", id)
                .param("ws", result.getWorkspaceId())
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", result.getAboutAccountId())
                .param("at", Timestamp.from(result.getRecordedAt()))
                .update();
        return id;
    }
}
