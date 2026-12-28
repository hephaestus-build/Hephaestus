package de.tum.cit.aet.hephaestus.operations.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures;
import de.tum.cit.aet.hephaestus.operations.settings.spi.PublicUsagePolicy;
import de.tum.cit.aet.hephaestus.operations.settings.spi.UsagePeriod;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The public usage figures count no board review and no trial, their people or their feedback (ADR 0167 decision 3). */
class BoardReviewUsageCountIntegrationTest extends BaseIntegrationTest {
    private static final Instant DURING = Instant.parse("2025-06-01T10:00:00Z");
    private static final UsagePeriod PERIOD = new UsagePeriod(LocalDate.of(2025, 4, 1));

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private UsageReleaseStore releases;

    @Autowired
    private Reviews reviews;

    @Autowired
    private MentorFigures mentor;

    @Autowired
    private PublicUsagePolicy policy;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void shouldCountNothingOfABoardReview() {
        databaseTestUtils.cleanDatabase();
        Scenario scm = data.scenario();
        long ws = scm.workspace().getId();
        var rows = new BoardReviewRows(jdbc);
        var shown = data.result(scm, ResultOutcome.NOT_MET, DURING);
        rows.feedback(shown.getReviewId(), shown, "ON_WORK", "DELIVERED", null, true);
        var onlyOnBoards = data.member(ws);
        var ofBoard = data.result(
                new Scenario(
                        scm.workspace(),
                        onlyOnBoards,
                        scm.practice(),
                        data.onOtherWork(scm).item()),
                ResultOutcome.NOT_MET,
                DURING);
        var before = totals();

        rows.asBoardReview(ofBoard.getReviewId());

        assertLostOne(before, totals(), "PRACTICE_REVIEWS", "REVIEWED_PEOPLE", "DISTINCT_PEOPLE");
    }

    @Test
    void shouldCountNothingOfATrial() {
        Scenario scm = data.scenario();
        var tried = data.result(scm, ResultOutcome.NOT_MET, DURING);
        new BoardReviewRows(jdbc).feedback(tried.getReviewId(), tried, "ON_WORK", "DELIVERED", null, true);
        var before = totals();

        // A review keeps the kind that it was created with, so the seeded review is rewritten.
        jdbc.sql("SET LOCAL session_replication_role = replica;"
                        + " UPDATE review SET kind = 'TRIAL', origin = 'TRIAL', audience = 'OPERATIONAL' WHERE id = ?;"
                        + " SET LOCAL session_replication_role = origin")
                .param(tried.getReviewId())
                .update();

        assertLostOne(before, totals(), "PRACTICE_REVIEWS", "REVIEWED_PEOPLE", "FEEDBACK_DELIVERED", "DISTINCT_PEOPLE");
    }

    private static void assertLostOne(Map<String, Long> before, Map<String, Long> after, String... figures) {
        for (var figure : figures)
            assertThat(after.getOrDefault(figure, 0L)).as(figure).isEqualTo(before.getOrDefault(figure, 0L) - 1);
    }

    private Map<String, Long> totals() {
        return new UsageReleaser(releases, reviews, mentor, policy)
                .counts(PERIOD, PERIOD).stream().collect(Collectors.toMap(UsageCount::figure, UsageCount::total));
    }
}
