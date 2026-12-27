package de.tum.cit.aet.hephaestus.operations.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures;
import de.tum.cit.aet.hephaestus.operations.settings.spi.PublicUsagePolicy;
import de.tum.cit.aet.hephaestus.operations.settings.spi.UsagePeriod;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The public usage figures count no team review and no trial, their people or their feedback (ADR 0167 decision 3). */
class TeamReviewUsageCountIntegrationTest extends BaseIntegrationTest {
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
    void shouldCountNothingOfATeamReview() {
        databaseTestUtils.cleanDatabase();
        Scenario scm = data.scenario();
        long ws = scm.workspace().getId();
        var rows = new TeamReviewRows(jdbc);
        var shown = data.result(scm, ResultOutcome.NOT_MET, DURING);
        rows.feedback(shown.getReviewId(), shown, "ON_WORK", "DELIVERED", null, true);
        var onlyInTeams = data.member(ws);
        var ofTeam = data.result(
                new Scenario(
                        scm.workspace(),
                        onlyInTeams,
                        scm.practice(),
                        data.onOtherWork(scm).item()),
                ResultOutcome.NOT_MET,
                DURING);
        rows.feedback(ofTeam.getReviewId(), ofTeam, "ON_WORK", "DELIVERED", null, true);
        var before = totals();

        rows.readBy(ofTeam.getReviewId(), rows.team(ws, Objects.requireNonNull(onlyInTeams.getId())));
        var after = totals();

        assertEachFigureLostOne(before, after);
    }

    @Test
    void shouldCountNothingOfATrial() {
        Scenario scm = data.scenario();
        var tried = data.result(scm, ResultOutcome.NOT_MET, DURING);
        new TeamReviewRows(jdbc).feedback(tried.getReviewId(), tried, "ON_WORK", "DELIVERED", null, true);
        var before = totals();

        // A review keeps the kind that it was created with, so the seeded review is rewritten.
        jdbc.sql("SET LOCAL session_replication_role = replica;"
                        + " UPDATE review SET kind = 'TRIAL', origin = 'TRIAL', audience = 'OPERATIONAL' WHERE id = ?;"
                        + " SET LOCAL session_replication_role = origin")
                .param(tried.getReviewId())
                .update();

        assertEachFigureLostOne(before, totals());
    }

    private static void assertEachFigureLostOne(Map<String, Long> before, Map<String, Long> after) {
        for (var figure : new String[] {"PRACTICE_REVIEWS", "REVIEWED_PEOPLE", "FEEDBACK_DELIVERED", "DISTINCT_PEOPLE"})
            assertThat(after.getOrDefault(figure, 0L)).as(figure).isEqualTo(before.getOrDefault(figure, 0L) - 1);
    }

    private Map<String, Long> totals() {
        return new UsageReleaser(releases, reviews, mentor, policy)
                .counts(PERIOD, PERIOD).stream().collect(Collectors.toMap(UsageCount::figure, UsageCount::total));
    }
}
