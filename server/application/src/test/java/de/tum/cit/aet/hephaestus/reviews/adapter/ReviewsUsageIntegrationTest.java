package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The public totals count each person once, and nothing of a team review (ADR 0167 decision 3) or a trial. */
class ReviewsUsageIntegrationTest extends BaseIntegrationTest {
    private static final Instant DURING = Instant.parse("2025-06-01T10:00:00Z");

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private Reviews reviews;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void shouldCountNothingOfATeamReview() {
        databaseTestUtils.cleanDatabase();
        Scenario scm = data.scenario();
        long ws = scm.workspace().getId();
        var rows = new TeamReviewRows(jdbc);
        data.result(scm, ResultOutcome.NOT_MET, DURING);
        var onlyInTeams = data.member(ws);
        var ofTeam = data.result(
                new Scenario(
                        scm.workspace(),
                        onlyInTeams,
                        scm.practice(),
                        data.onOtherWork(scm).item()),
                ResultOutcome.NOT_MET,
                DURING);
        var before = reviews.usage();

        rows.readBy(ofTeam.getReviewId(), rows.team(ws, Objects.requireNonNull(onlyInTeams.getId())));
        var after = reviews.usage();

        assertThat(after).isEqualTo(new Reviews.Usage(before.workspaces(), before.people() - 1, before.work() - 1));
    }

    @Test
    void shouldCountNothingOfATrial() {
        Scenario scm = data.scenario();
        var tried = data.result(scm, ResultOutcome.NOT_MET, DURING);
        var before = reviews.usage();

        // A review keeps the kind that it was created with, so the seeded review is rewritten.
        jdbc.sql("SET LOCAL session_replication_role = replica;"
                        + " UPDATE review SET kind = 'TRIAL', origin = 'TRIAL', audience = 'OPERATIONAL' WHERE id = ?;"
                        + " SET LOCAL session_replication_role = origin")
                .param(tried.getReviewId())
                .update();

        assertThat(reviews.usage())
                .isEqualTo(new Reviews.Usage(before.workspaces() - 1, before.people() - 1, before.work() - 1));
    }

    @Test
    void shouldCountAPersonOfTwoWorkspacesOnce() {
        Scenario first = data.scenario();
        Scenario second = data.scenario();
        data.result(first, ResultOutcome.MET, DURING);
        data.result(second, ResultOutcome.MET, DURING);
        var before = reviews.usage();
        jdbc.sql(
                        "INSERT INTO membership(workspace_id,account_id,role,hidden,review_selected,public_activity_seen,joined_at)"
                                + " VALUES (?,?,'MEMBER',false,false,false,now())")
                .params(
                        second.workspace().getId(),
                        Objects.requireNonNull(first.account().getId()))
                .update();

        data.result(
                new Scenario(
                        second.workspace(),
                        first.account(),
                        second.practice(),
                        data.onOtherWork(second).item()),
                ResultOutcome.MET,
                DURING);

        assertThat(reviews.usage())
                .isEqualTo(new Reviews.Usage(before.workspaces(), before.people(), before.work() + 1));
    }
}
