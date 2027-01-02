package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.history.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The public totals count each person once, and nothing of a board review or a trial. */
class ReviewsUsageIntegrationTest extends BaseIntegrationTest {
    private static final Instant DURING = Instant.parse("2025-06-01T10:00:00Z");

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private Reviews reviews;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Test
    void shouldCountNothingOfABoardReview() {
        databaseTestUtils.cleanDatabase();
        Scenario scm = data.scenario();
        long ws = scm.workspace().getId();
        var rows = new BoardReviewRows(jdbc);
        data.check(scm, CheckOutcome.NOT_MET, DURING);
        var onlyOnBoards = data.member(ws);
        var ofBoard = data.check(
                new Scenario(
                        scm.workspace(),
                        onlyOnBoards,
                        scm.practice(),
                        data.onOtherWork(scm).item()),
                CheckOutcome.NOT_MET,
                DURING);
        var before = reviews.usage();

        rows.asBoardReview(ofBoard.getReviewId());
        var after = reviews.usage();

        assertThat(after).isEqualTo(new Reviews.Usage(before.workspaces(), before.people() - 1, before.work() - 1));
    }

    @Test
    void shouldCountNothingOfATrial() {
        Scenario scm = data.scenario();
        var tried = data.check(scm, CheckOutcome.NOT_MET, DURING);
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
        data.check(first, CheckOutcome.MET, DURING);
        data.check(second, CheckOutcome.MET, DURING);
        var before = reviews.usage();
        jdbc.sql("INSERT INTO membership(workspace_id,account_id,role,hidden,review_selected,joined_at)"
                        + " VALUES (?,?,'MEMBER',false,false,now())")
                .params(
                        second.workspace().getId(),
                        Objects.requireNonNull(first.account().getId()))
                .update();

        data.check(
                new Scenario(
                        second.workspace(),
                        first.account(),
                        second.practice(),
                        data.onOtherWork(second).item()),
                CheckOutcome.MET,
                DURING);

        assertThat(reviews.usage())
                .isEqualTo(new Reviews.Usage(before.workspaces(), before.people(), before.work() + 1));
    }
}
