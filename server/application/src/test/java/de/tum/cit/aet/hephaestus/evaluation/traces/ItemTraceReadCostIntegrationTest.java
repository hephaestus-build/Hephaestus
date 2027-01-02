package de.tum.cit.aet.hephaestus.evaluation.traces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewFilterParams;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

class ItemTraceReadCostIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    SqlReadMeasurement reads;

    @Autowired
    ReviewSummaryQueryService summaries;

    @Autowired
    ItemTraces traces;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    @Test
    void shouldReadAPageOfReviewsAndTheirWorksTraceInAFixedNumberOfStatementsWhateverTheirWorkflowsAndRuns(
            @Autowired JdbcClient answers) {
        List<UUID> recorded = new ArrayList<>();
        Map<UUID, UUID> eventOfReview = new HashMap<>();
        long member = Objects.requireNonNull(scenario.account().getId());
        IntConsumer reviews = count -> {
            for (int i = 0; i < count; i++) {
                var at = Instant.now();
                var review = data.activeReview(
                        scenario,
                        member,
                        ReviewStatus.RUNNING,
                        at,
                        member,
                        ReviewKind.ITEM,
                        ReviewVersionKind.ITEM_REVISION,
                        ReviewAudience.OPERATIONAL);
                data.ask(review, "second-workflow");
                if (recorded.size() >= 2) data.ask(review, "third-workflow");
                transactions.executeWithoutResult(status -> BoardAnswerRows.store(
                        answers,
                        review.getWorkspaceId(),
                        review.getId(),
                        review.getItemId(),
                        Objects.requireNonNull(review.getItemVersion()),
                        "place",
                        "A name is missing.",
                        at));
                data.scriptCall(review);
                if (recorded.size() % 2 == 0) eventOfReview.put(review.getId(), startedByEvent(review));
                if (recorded.size() == 1) data.commentAt(review, at);
                recorded.add(review.getId());
            }
        };
        long ws = scenario.workspace().getId();
        long itemId = Objects.requireNonNull(scenario.item().getId());
        var everything = new ReviewFilterParams(null, null, null, null, null, null, null, null, null);

        reviews.accept(2);
        var fewList = OrganizationJobs.workspace(ws)
                .call(() -> reads.measure(() -> summaries.list(ws, everything, PageRequest.of(0, 100))));
        var fewTrace = OrganizationJobs.workspace(ws).call(() -> reads.measure(() -> traces.trace(ws, itemId, member)));
        reviews.accept(8);
        var manyList = OrganizationJobs.workspace(ws)
                .call(() -> reads.measure(() -> summaries.list(ws, everything, PageRequest.of(0, 100))));
        var manyTrace =
                OrganizationJobs.workspace(ws).call(() -> reads.measure(() -> traces.trace(ws, itemId, member)));

        assertThat(fewList.value().getContent()).hasSize(2);
        assertThat(manyList.value().getContent()).hasSize(10);
        for (int review = 0; review < recorded.size(); review++) {
            var id = recorded.get(review);
            var summary = manyList.value().getContent().stream()
                    .filter(s -> s.id().equals(id))
                    .findFirst()
                    .orElseThrow();
            assertThat(summary.practices()).isEmpty();
            assertThat(summary.workflows()).hasSize(review < 2 ? 2 : 3);
            var outcomes = Objects.requireNonNull(summary.checks());
            assertThat(outcomes.met()).isZero();
            assertThat(outcomes.notMet()).isOne();
            assertThat(summary.jobCount()).isEqualTo(1);
            assertThat(summary.feedback().delivered()).isEqualTo(review == 1 ? 1 : 0);
            var event = eventOfReview.get(id);
            if (event == null) {
                assertThat(summary.startedBy()).isNull();
            } else {
                assertThat(Objects.requireNonNull(summary.startedBy()).id()).isEqualTo(event);
            }
        }
        assertThat(manyTrace.value().reviews()).hasSize(10);
        assertThat(manyTrace.value().questions())
                .extracting(question -> question.reviewId())
                .containsExactlyInAnyOrderElementsOf(recorded);
        assertThat(manyTrace.value().questions())
                .allSatisfy(question -> assertThat(question.answered()).isOne());
        assertThat(manyList.cost().statements()).isEqualTo(fewList.cost().statements());
        assertThat(manyTrace.cost().statements()).isEqualTo(fewTrace.cost().statements());
    }

    private UUID startedByEvent(Review review) {
        var event = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
            VALUES(:id,:ws,:item,'opened',:version,:at,'WEBHOOK')
            """)
                .param("id", event)
                .param("ws", review.getWorkspaceId())
                .param("item", review.getItemId())
                .param("version", review.getItemVersion())
                .param("at", Timestamp.from(review.getOrderedAt()))
                .update();
        OccasionHistory.decide(event, "STARTED", null, null);
        jdbc.sql("UPDATE review SET origin='EVENT',requested_by_id=NULL,event_id=:event WHERE id=:review")
                .param("event", event)
                .param("review", review.getId())
                .update();
        return event;
    }
}
