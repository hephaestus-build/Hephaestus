package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.EmergencyStops;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;

/** An emergency stop ends what runs. An engine that nobody can reach, as after a crash, ends nothing. */
class EmergencyStopIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private RuntimeStarts starts;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ReviewRunRepository runs;

    @Autowired
    private ReviewTargetRepository targets;

    @Autowired
    private ReviewRequestTransactions transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private long workspace;
    private UUID running;
    private UUID waiting;

    @BeforeEach
    void oneReviewRunsAndOneWaits() {
        databaseTestUtils.cleanDatabase();
        EmergencyStops.forget(jdbc);
        var scenario = data.scenario();
        workspace = scenario.workspace().getId();
        running = review(scenario, true);
        waiting = review(data.onOtherWork(scenario), false);
    }

    @AfterEach
    void forgetTheStop() {
        EmergencyStops.forget(jdbc);
    }

    @Test
    void shouldEndTheRunningReviewOnceAndStartOnlyTheWaitingOneAfterTheRelease() {
        EmergencyStops.stop(jdbc);
        dispatch();

        var ended = review(running);
        assertThat(ended.getStatus()).isEqualTo(ReviewStatus.CANCELLED);
        assertThat(ended.getStopReason()).isEqualTo(ReviewStopReason.CANCELLED_BY_ADMIN);
        assertThat(run(running).getEndedAt()).isNotNull();
        var closed = closures(running);
        assertThat(closed)
                .as("the checked practice keeps its end, the open one gets a reason")
                .containsExactlyInAnyOrder("checked null", "stopped STOPPED");
        assertThat(review(waiting).getStatus()).isEqualTo(ReviewStatus.QUEUED);
        assertThat(run(waiting).getLastStartAttemptAt()).as("no start").isNull();
        assertThat(closures(waiting)).containsOnly("open null");

        EmergencyStops.release(jdbc);
        dispatch();

        assertThat(run(waiting).getLastStartAttemptAt()).as("a start").isNotNull();
        var after = review(running);
        assertThat(after.getStatus()).isEqualTo(ReviewStatus.CANCELLED);
        assertThat(after.getCompletedAt()).isEqualTo(ended.getCompletedAt());
        assertThat(closures(running)).isEqualTo(closed);
    }

    @Test
    void shouldEndTheRunningReviewWhenTheStopEndedBeforeTheNextPass() {
        EmergencyStops.stop(jdbc);
        EmergencyStops.release(jdbc);
        dispatch();

        assertThat(review(running).getStopReason()).isEqualTo(ReviewStopReason.CANCELLED_BY_ADMIN);
        assertThat(run(waiting).getLastStartAttemptAt()).isNotNull();
    }

    @Test
    void shouldKeepAReviewThatStartedAfterTheRelease() {
        EmergencyStops.stop(jdbc);
        EmergencyStops.release(jdbc);
        jdbc.update(
                "UPDATE review SET checks=jsonb_set(checks,'{startedAt}',to_jsonb(CAST(? AS text))) WHERE id=?",
                Instant.now().plusSeconds(5).toString(),
                running);

        dispatch();

        assertThat(review(running).getStatus()).isEqualTo(ReviewStatus.RUNNING);
    }

    /** The test profile has no engine, so each request to it fails as it does after a crash. */
    @Test
    void shouldKeepTheRunningReviewWhenTheEngineCannotBeReached() {
        dispatch();
        dispatch();

        assertThat(review(running).getStatus()).isEqualTo(ReviewStatus.RUNNING);
        assertThat(run(running).getEndedAt()).isNull();
        assertThat(closures(running)).containsExactlyInAnyOrder("checked null", "open null");
    }

    /** Without the lock of the schedule, which skips a second pass in the same second. */
    private void dispatch() {
        AopTestUtils.<RuntimeStarts>getUltimateTargetObject(starts).dispatch();
    }

    private Review review(UUID id) {
        return reviews.findByIdAndWorkspaceId(id, workspace).orElseThrow();
    }

    private ReviewRun run(UUID review) {
        return transactions.readOfWorkspace(
                workspace,
                () -> runs.findByWorkspaceIdAndReviewId(workspace, review).getFirst());
    }

    private List<String> closures(UUID review) {
        return transactions.readOfWorkspace(
                workspace,
                () -> targets.findByWorkspaceIdAndReviewIdOrderById(workspace, review).stream()
                        .map(target -> (target.getClosedAt() == null
                                        ? "open "
                                        : "checked".equals(target.getClosureDigest()) ? "checked " : "stopped ")
                                + target.getReason())
                        .toList());
    }

    /** A review with one practice on two targets. While it runs, the first target is checked. */
    private UUID review(Scenario scenario, boolean started) {
        var at = Instant.now().minus(Duration.ofMinutes(5));
        long author = Objects.requireNonNull(scenario.account().getId());
        var review = data.activeReview(scenario, author, ReviewStatus.QUEUED, at, null);
        return transactions.writeOfWorkspace(workspace, () -> {
            var version = RuntimeProtocol.object().put("workflow", "default");
            var run = new ReviewRun(workspace, review.getId(), version, version.arrayNode(), null, at);
            if (started) {
                var stored = reviews.lockByIdAndWorkspaceId(review.getId(), workspace)
                        .orElseThrow();
                assertThat(stored.start(at)).isTrue();
                run.acknowledge(at);
            }
            runs.saveAndFlush(run);
            var practice = scenario.practice();
            long practiceVersion = practice.getCurrentVersion().getId();
            var first = new ReviewTarget(
                    run, practice.getId(), practiceVersion, scenario.item().getId(), author, "AUTHOR");
            if (started) first.close("checked", RuntimeProtocol.object().put("kind", "checked"), null, null, at);
            targets.saveAndFlush(first);
            targets.saveAndFlush(new ReviewTarget(
                    run, practice.getId(), practiceVersion, scenario.item().getId(), null, null));
            return review.getId();
        });
    }
}
