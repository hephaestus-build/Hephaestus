package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Which run a new run continues, and what it reads from that run. */
class EarlierRunIntegrationTest extends BaseIntegrationTest {
    private static final Instant NOON = Instant.parse("2026-12-30T12:00:00Z");

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewRunRepository runs;

    @Autowired
    private ReviewTargetRepository targets;

    @Autowired
    private BoardReviewRequesters requesters;

    @Autowired
    private ReviewRequestTransactions transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Scenario scenario;
    private long workspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        workspace = scenario.workspace().getId();
    }

    @Test
    void shouldContinueTheNewestReviewOfTheItemWhenItsResultWasRecordedBeforeAnOlderOnes() {
        var older = run(reviewed(scenario, NOON, NOON.plus(Duration.ofHours(2))), "default", true);
        var newer = run(
                reviewed(scenario, NOON.plus(Duration.ofHours(1)), NOON.plus(Duration.ofHours(1))), "default", true);

        assertThat(earlier(UUID.randomUUID())).contains(newer.getRunId());
        assertThat(earlier(newer.getReviewId()))
                .as("a review does not continue itself")
                .contains(older.getRunId());
    }

    @Test
    void shouldContinueNothingWhenNoEndedRunOfTheWorkflowGaveTheItemACheck() {
        run(reviewed(data.onOtherWork(scenario), NOON, NOON), "default", true);
        run(reviewed(scenario, NOON, NOON), "another", true);
        run(reviewed(scenario, NOON, NOON), "default", false);
        var withoutCheck = run(reviewed(scenario, NOON, NOON), "default", true);
        transactions.writeOfWorkspace(
                workspace,
                () -> jdbc.update(
                        "UPDATE review_target SET check_id=NULL WHERE workspace_id=? AND run_id=?",
                        workspace,
                        withoutCheck.getRunId()));
        var cancelled = run(reviewed(scenario, NOON, NOON), "default", true);
        // A review keeps its last status, so only the fixture can turn a complete one into a cancelled one.
        PostgreSQLTestContainer.ownerJdbc()
                .execute("BEGIN; ALTER TABLE review DISABLE TRIGGER USER; UPDATE review SET status='CANCELLED',"
                        + " stop_reason='CANCELLED_BY_ADMIN' WHERE id='" + cancelled.getReviewId()
                        + "'; ALTER TABLE review ENABLE TRIGGER USER; COMMIT;");
        var elsewhere = data.inAnotherWorkspace(scenario);
        run(reviewed(elsewhere, NOON, NOON), "default", true);

        assertThat(earlier(UUID.randomUUID())).isEmpty();
    }

    @Test
    void shouldReadTheResultsOfARunWithoutThoseMarkedIncorrect() {
        var check = reviewed(scenario, NOON, NOON);
        var run = run(check, "default", true);

        assertThat(answered(workspace, run))
                .extracting(
                        ReviewTargetRepository.Answered::getPractice,
                        ReviewTargetRepository.Answered::getPerson,
                        ReviewTargetRepository.Answered::getRole,
                        ReviewTargetRepository.Answered::getCheck,
                        ReviewTargetRepository.Answered::getRevision)
                .containsExactly(tuple(
                        scenario.practice().getId(),
                        scenario.account().getId(),
                        check.getAboutRole(),
                        check.getId(),
                        check.getRevision()));
        assertThat(answered(data.scenario().workspace().getId(), run))
                .as("another workspace")
                .isEmpty();

        data.mark(
                check,
                CheckMarkKind.INCORRECT,
                Objects.requireNonNull(scenario.account().getId()));

        assertThat(answered(workspace, run)).isEmpty();
    }

    @Test
    void shouldAskForTheRequesterOnlyWhileTheReviewCarriesTheirWords() {
        var review = reviewed(scenario, NOON, NOON).getReviewId();
        var requester = scenario.account().getId();
        jdbc.update("UPDATE review SET requested_by_id=? WHERE workspace_id=? AND id=?", requester, workspace, review);
        assertThat(requesters.requesterOf(workspace, review)).as("no question").isEmpty();

        jdbc.update("UPDATE review SET question='Is the retry safe?' WHERE workspace_id=? AND id=?", workspace, review);

        assertThat(requesters.requesterOf(workspace, review))
                .hasValueSatisfying(asked -> assertThat(asked.accountId()).isEqualTo(requester));
        assertThat(requesters.requesterOf(data.scenario().workspace().getId(), review))
                .as("another workspace")
                .isEmpty();

        jdbc.update(
                "UPDATE review SET requested_by_id=NULL,cause_source='SESSION',cause_id='shared:5' WHERE workspace_id=? AND id=?",
                workspace,
                review);

        assertThat(requesters.requesterOf(workspace, review))
                .as("the question of a session")
                .isEmpty();
    }

    private List<UUID> earlier(UUID review) {
        return transactions.readOfWorkspace(
                workspace,
                () -> runs.earlier(workspace, scenario.item().getId(), review, "default").stream()
                        .toList());
    }

    private List<ReviewTargetRepository.Answered> answered(long of, ReviewRun run) {
        return transactions.readOfWorkspace(of, () -> targets.answered(of, run.getRunId()));
    }

    private ReviewCheck reviewed(Scenario of, Instant orderedAt, Instant recordedAt) {
        return data.check(of, CheckOutcome.NOT_MET, orderedAt, recordedAt);
    }

    /** The run of the workflow that gave the check. */
    private ReviewRun run(ReviewCheck check, String workflow, boolean ended) {
        return transactions.writeOfWorkspace(check.getWorkspaceId(), () -> {
            var version = RuntimeProtocol.object().put("workflow", workflow);
            var run = new ReviewRun(
                    check.getWorkspaceId(), check.getReviewId(), version, version.arrayNode(), null, NOON);
            if (ended) run.record(1, "finished", NOON);
            runs.saveAndFlush(run);
            var target = new ReviewTarget(
                    run,
                    check.getPracticeId(),
                    Objects.requireNonNull(check.getPracticeVersionId()),
                    check.getItemId(),
                    check.getAboutAccountId(),
                    check.getAboutRole());
            target.close("digest", RuntimeProtocol.object(), check.getId(), null, NOON);
            targets.saveAndFlush(target);
            return run;
        });
    }
}
