package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDestinationCountDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewFeedbackSort;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.OpenWork;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.reactive.server.WebTestClient;

class FeedbackListReadCostIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final FeedbackQueryFilter ALL =
            new FeedbackQueryFilter(null, null, null, null, null, null, null, null, null);

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private FeedbackReadService feedback;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private WebTestClient http;

    private final List<ReviewIntegrationData.Scenario> reviewed = new ArrayList<>();

    @Autowired
    private QueryPlans plans;

    @Autowired
    private PublishedCriteria published;

    private ReviewIntegrationData.Scenario scenario;
    private final List<UUID> ids = new ArrayList<>();
    private UUID foreignId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = monitored.of(data.scenario());
        monitored.openToEverybody(scenario);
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
    void shouldKeepTheKindAndToolOfRemovedWorkAcrossPages() {
        long workspaceId = scenario.workspace().getId();
        assertThat(reviewed).hasSize(2);
        for (var item : reviewed) {
            assertThat(WorkFixtures.withdraw(
                            workspaceId,
                            Objects.requireNonNull(item.item().getActingConnectionId()),
                            item.item().getId()))
                    .isTrue();
        }
        var filter = new FeedbackQueryFilter(null, null, "github.pull_request", null, "GITHUB", null, null, null, null);
        var first = feedback.list(workspaceId, filter, PageRequest.of(0, 1), OpenWork.ALL);
        assertThat(first.getTotalElements()).isEqualTo(2);
        assertThat(first.getContent()).extracting(ReviewFeedbackDTO::id).containsExactly(ids.getLast());
        assertThat(feedback.list(workspaceId, filter, PageRequest.of(1, 1), OpenWork.ALL)
                        .getContent())
                .extracting(ReviewFeedbackDTO::id)
                .containsExactly(ids.getFirst());
    }

    @Test
    void shouldKeepOperatorFeedbackListReadsBoundedAsThePageGrows() {
        var small = reads.measure(
                () -> feedback.list(scenario.workspace().getId(), ALL, PageRequest.of(0, 32), OpenWork.ALL));
        assertThat(small.value().getContent())
                .extracting(ReviewFeedbackDTO::id)
                .containsExactlyInAnyOrderElementsOf(ids);
        growPage();

        var larger = reads.measure(
                () -> feedback.list(scenario.workspace().getId(), ALL, PageRequest.of(0, 32), OpenWork.ALL));

        assertThat(larger.value().getContent())
                .extracting(ReviewFeedbackDTO::id)
                .containsExactlyInAnyOrderElementsOf(ids)
                .doesNotContain(foreignId);
        assertThat(larger.value().getContent())
                .containsAll(small.value().getContent())
                .allSatisfy(row -> assertThat(row.withdrawn()).isFalse());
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
        var practice = filteredPractice();
        var onPractice =
                new ReviewIntegrationData.Scenario(scenario.workspace(), scenario.account(), practice, scenario.item());
        var oldest = recordedFeedback(onPractice, 10);
        var middle = recordedFeedback(onPractice, 11);
        recordedFeedback(scenario, 12);
        var newest = recordedFeedback(onPractice, 13);
        published.practice(workspaceId, "filtered", "Another title", "Other words.");

        var filter = filter("filtered", ReviewFeedbackSort.NEWEST);
        var first = feedback.list(workspaceId, filter, PageRequest.of(0, 2), OpenWork.ALL);
        assertThat(first.getContent()).extracting(ReviewFeedbackDTO::id).containsExactly(newest, middle);
        assertThat(first.getTotalElements()).isEqualTo(3);
        assertThat(feedback.list(workspaceId, filter, PageRequest.of(1, 2), OpenWork.ALL)
                        .getContent())
                .extracting(ReviewFeedbackDTO::id)
                .containsExactly(oldest);
        assertThat(feedback.count(workspaceId, filter, OpenWork.ALL)).isEqualTo(3);
        assertThat(feedback.destinations(workspaceId, filter, OpenWork.ALL))
                .extracting(FeedbackDestinationCountDTO::count)
                .containsExactly(3);
        assertThat(feedback.list(
                                workspaceId,
                                filter("filtered", ReviewFeedbackSort.OLDEST),
                                PageRequest.of(0, 2),
                                OpenWork.ALL)
                        .getContent())
                .extracting(ReviewFeedbackDTO::id)
                .containsExactly(oldest, middle);
        var none = filter("unknown", ReviewFeedbackSort.NEWEST);
        assertThat(feedback.list(workspaceId, none, PageRequest.of(0, 2), OpenWork.ALL)
                        .getTotalElements())
                .isZero();
        assertThat(feedback.destinations(workspaceId, none, OpenWork.ALL)).isEmpty();
    }

    @Test
    void shouldReadAFilteredPageOfFiftyWithTheStatementsOfAPageOfOne() {
        long workspaceId = scenario.workspace().getId();
        var onPractice = new ReviewIntegrationData.Scenario(
                scenario.workspace(), scenario.account(), filteredPractice(), scenario.item());
        var filter = filter("filtered", ReviewFeedbackSort.NEWEST);
        recordedFeedback(onPractice, 10);
        var one = reads.measure(() -> feedback.list(workspaceId, filter, PageRequest.of(0, 64), OpenWork.ALL));
        for (int index = 11; index < 60; index++) recordedFeedback(onPractice, index);

        var fifty = reads.measure(() -> feedback.list(workspaceId, filter, PageRequest.of(0, 64), OpenWork.ALL));

        assertThat(one.value().getContent()).hasSize(1);
        assertThat(fifty.value().getContent()).hasSize(50);
        assertThat(fifty.cost().statements())
                .as("one=%s, fifty=%s", one.cost(), fifty.cost())
                .isEqualTo(one.cost().statements());
        assertThat(plans.fullScans(fifty.sql())).isEmpty();
    }

    private LearningEntries.Entry filteredPractice() {
        long workspaceId = scenario.workspace().getId();
        published.practice(workspaceId, "filtered", "Words.");
        return published.practiceInUse(workspaceId, "filtered");
    }

    private static FeedbackQueryFilter filter(String practice, ReviewFeedbackSort sort) {
        return new FeedbackQueryFilter(null, null, null, practice, null, null, sort, null, null);
    }

    private void growPage() {
        for (int index = 2; index < 8; index++) ids.add(recordedFeedback(scenario, index));
    }

    @Test
    void shouldKeepTotalsOnAnEmptyPage() {
        var page = feedback.list(scenario.workspace().getId(), ALL, PageRequest.of(99, 2), OpenWork.ALL);

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getNumber()).isEqualTo(99);
    }

    @Autowired
    private FindingRepository findings;

    private UUID recordedFeedback(ReviewIntegrationData.Scenario owner, int index) {
        var at = AT.plusSeconds(index);
        boolean foreign = !owner.workspace().getId().equals(scenario.workspace().getId());
        var work = foreign ? data.onOtherWork(owner) : monitored.another(owner);
        if (!foreign) reviewed.add(work);
        var check = data.operationalCheck(work, CheckOutcome.NOT_MET, at);
        data.commentAt(check, at);
        return findings.findSeen(check.getWorkspaceId(), List.of(check.getId()))
                .getFirst()
                .getId();
    }
}
