package de.tum.cit.aet.hephaestus.operations.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.operations.usage.spi.UsageCount;
import de.tum.cit.aet.hephaestus.operations.usage.spi.UsageCounts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The public usage figures count no team review, its people or its feedback (ADR 0167 decision 3). */
class TeamReviewUsageCountIntegrationTest extends BaseIntegrationTest {
    private static final Instant DURING = Instant.parse("2025-06-01T10:00:00Z");
    private static final LocalDateTime PERIOD = LocalDateTime.parse("2025-04-01T00:00:00");

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private List<UsageCounts> owners;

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

        for (var figure : new String[] {"PRACTICE_REVIEWS", "REVIEWED_PEOPLE", "FEEDBACK_DELIVERED", "DISTINCT_PEOPLE"})
            assertThat(after.getOrDefault(figure, 0L)).as(figure).isEqualTo(before.getOrDefault(figure, 0L) - 1);
    }

    private Map<String, Long> totals() {
        return owners.stream()
                .flatMap(owner -> owner.count(PERIOD, PERIOD).stream())
                .collect(Collectors.toMap(UsageCount::figure, UsageCount::total));
    }
}
