package de.tum.cit.aet.hephaestus.evaluation.traces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewFilterParams;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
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
    PracticeVersionService versions;

    @Autowired
    ReviewPracticeRepository assignments;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
    }

    @Test
    void shouldReadAPageOfReviewsAndTheirWorksTraceInAFixedNumberOfStatementsWhateverTheirPracticesAndRuns() {
        var alongside = List.of(practice(), practice());
        List<ReviewCheck> recorded = new ArrayList<>();
        Map<UUID, UUID> eventOfReview = new HashMap<>();
        IntConsumer reviews = count -> {
            for (int review = 0; review < count; review++) {
                var at = Instant.now();
                var check = data.operationalCheck(
                        scenario, recorded.size() % 2 == 0 ? CheckOutcome.MET : CheckOutcome.NOT_MET, at);
                // The first reviews pin one practice alongside, the later ones two.
                pinAlongside(check, recorded.size() < 2 ? alongside.subList(0, 1) : alongside);
                data.scriptCall(check);
                // Every other review starts from an event of the work; the others keep their requester.
                if (recorded.size() % 2 == 0) eventOfReview.put(check.getReviewId(), startedByEvent(check));
                if (recorded.size() == 1) data.commentAt(check, at);
                recorded.add(check);
            }
        };
        long ws = scenario.workspace().getId();
        long itemId = Objects.requireNonNull(scenario.item().getId());
        var everything = new ReviewFilterParams(null, null, null, null, null, null, null, null, null, null);

        reviews.accept(2);
        var fewList = OrganizationJobs.workspace(ws)
                .call(() -> reads.measure(() -> summaries.list(ws, everything, PageRequest.of(0, 100))));
        var fewTrace = OrganizationJobs.workspace(ws).call(() -> reads.measure(() -> traces.trace(ws, itemId)));
        reviews.accept(8);
        var manyList = OrganizationJobs.workspace(ws)
                .call(() -> reads.measure(() -> summaries.list(ws, everything, PageRequest.of(0, 100))));
        var manyTrace = OrganizationJobs.workspace(ws).call(() -> reads.measure(() -> traces.trace(ws, itemId)));

        assertThat(fewList.value().getContent()).hasSize(2);
        assertThat(manyList.value().getContent()).hasSize(10);
        for (int review = 0; review < recorded.size(); review++) {
            var check = recorded.get(review);
            var summary = manyList.value().getContent().stream()
                    .filter(s -> s.id().equals(check.getReviewId()))
                    .findFirst()
                    .orElseThrow();
            boolean met = check.getOutcome() == CheckOutcome.MET;
            assertThat(summary.practices()).hasSize(review < 2 ? 2 : 3);
            var outcomes = Objects.requireNonNull(summary.checks());
            assertThat(outcomes.met()).isEqualTo(met ? 1 : 0);
            assertThat(outcomes.notMet()).isEqualTo(met ? 0 : 1);
            assertThat(summary.jobCount()).isEqualTo(1);
            assertThat(summary.feedback().delivered()).isEqualTo(review == 1 ? 1 : 0);
            var event = eventOfReview.get(check.getReviewId());
            if (event == null) {
                assertThat(summary.startedBy()).isNull();
            } else {
                assertThat(Objects.requireNonNull(summary.startedBy()).id()).isEqualTo(event);
            }
            var reviewed = summary.practices().stream()
                    .filter(practice ->
                            practice.practiceSlug().equals(scenario.practice().getSlug()))
                    .findFirst()
                    .orElseThrow();
            assertThat(reviewed.checks()).isEqualTo(outcomes);
        }
        assertThat(manyTrace.value().reviews()).hasSize(10);
        assertThat(manyList.cost().statements()).isEqualTo(fewList.cost().statements());
        assertThat(manyTrace.cost().statements()).isEqualTo(fewTrace.cost().statements());
    }

    private Practice practice() {
        return versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "pinned-alongside-" + UUID.randomUUID().toString().substring(0, 8),
                PracticeKind.of(scenario.item().getKind()),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenarioAccountId));
    }

    /** The review also pins {@code practices}, as a review of several practices on one work does. */
    private void pinAlongside(ReviewCheck check, List<Practice> practices) {
        var first = assignments
                .findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(check.getWorkspaceId(), check.getReviewId())
                .getFirst();
        practices.forEach(practice -> assignments.saveAndFlush(ReviewPractice.builder()
                .workspaceId(check.getWorkspaceId())
                .reviewId(check.getReviewId())
                .practiceId(Objects.requireNonNull(practice.getId()))
                .practiceVersionId(practice.getCurrentVersion().getId())
                .status(first.getStatus())
                .method(first.getMethod())
                .build()));
    }

    /** The check's review starts from an opened event of its work instead of a request. */
    private UUID startedByEvent(ReviewCheck check) {
        var event = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
            VALUES(:id,:ws,:item,'github.pull_request.opened',:version,:at,'WEBHOOK')
            """)
                .param("id", event)
                .param("ws", check.getWorkspaceId())
                .param("item", check.getItemId())
                .param("version", check.getRevision())
                .param("at", Timestamp.from(check.getRecordedAt()))
                .update();
        OccasionHistory.decide(event, "STARTED", null, null);
        jdbc.sql("UPDATE review SET origin='EVENT',requested_by_id=NULL,event_id=:event WHERE id=:review")
                .param("event", event)
                .param("review", check.getReviewId())
                .update();
        return event;
    }
}
