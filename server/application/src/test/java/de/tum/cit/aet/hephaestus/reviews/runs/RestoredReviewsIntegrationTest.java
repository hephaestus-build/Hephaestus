package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** What a restore hold ends, what it keeps, and what a release does not bring back. */
class RestoredReviewsIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private RestoreBarrierHistory stop;

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ReviewTermination termination;

    @Autowired
    private ReviewRequestTransactions transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private OrganizationJobAspect organizationJobs;

    private RestoredReviews recovery;
    private Scenario scenario;
    private long person;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM restore_barrier WHERE id = 1");
        scenario = data.scenario();
        person = Objects.requireNonNull(scenario.account().getId());
        var schedule =
                new AspectJProxyFactory(new RestoredReviews(stop, workspaces, reviews, termination, transactions));
        schedule.setProxyTargetClass(true);
        schedule.addAspect(organizationJobs);
        recovery = schedule.getProxy();
        data = fixtureSql.asCaller(data);
        admissions = fixtureSql.asCaller(admissions);
    }

    @UnboundEntryPoint
    @Test
    void shouldEndTheRunningReviewsOfEveryWorkspaceAndKeepTheirResultsAndTheQueue() {
        var withCheck = running(scenario);
        admissions.admit(withCheck, admissions.candidate(withCheck, CheckOutcome.NOT_MET));
        var elsewhere = running(data.inAnotherWorkspace(scenario));
        var queued = queued();
        set(true, Instant.now());

        recovery.endRunning();

        assertThat(state(withCheck.review().getId())).isEqualTo(tuple("CANCELLED", "RESTORE_HOLD"));
        assertThat(state(elsewhere.review().getId())).isEqualTo(tuple("CANCELLED", "RESTORE_HOLD"));
        assertThat(state(queued)).isEqualTo(tuple("QUEUED", null));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_check WHERE review_id = ?",
                        Integer.class,
                        withCheck.review().getId()))
                .isOne();
        assertThatThrownBy(() -> admissions.admit(elsewhere, admissions.candidate(elsewhere, CheckOutcome.NOT_MET)))
                .as("a late answer")
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** The server can go down, or an admin can release the stop, before the reviews ended. */
    @UnboundEntryPoint
    @Test
    void shouldEndOnlyTheReviewsFromBeforeTheStopAlsoAfterItsRelease() {
        var before = running(scenario);
        set(false, Instant.now());
        var after = running(data.onOtherWork(scenario));

        recovery.endRunning();
        recovery.endRunning();

        assertThat(state(before.review().getId())).isEqualTo(tuple("CANCELLED", "RESTORE_HOLD"));
        assertThat(state(after.review().getId())).isEqualTo(tuple("RUNNING", null));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review WHERE workspace_id = ?",
                        Integer.class,
                        scenario.workspace().getId()))
                .as("nothing asks for the ended review again")
                .isEqualTo(2);
    }

    @UnboundEntryPoint
    @Test
    void shouldEndAReviewThatStartedAtTheTimeOfTheStop() {
        var at = Instant.parse("2026-12-31T10:00:00.000001Z");
        var same = running(scenario);
        jdbc.update(
                "UPDATE review SET checks = jsonb_set(checks, '{startedAt}', to_jsonb(CAST(? AS text))) WHERE id = ?",
                at.toString(),
                same.review().getId());
        set(true, at);

        recovery.endRunning();

        assertThat(state(same.review().getId())).isEqualTo(tuple("CANCELLED", "RESTORE_HOLD"));
    }

    private ReviewAdmissionData.Pending running(Scenario of) {
        var pending = admissions.pending(of, Instant.now(), of.account().getId());
        admissions.running(pending);
        return pending;
    }

    private UUID queued() {
        return data.activeReview(data.onOtherWork(scenario), person, ReviewStatus.QUEUED, Instant.now(), person)
                .getId();
    }

    @AfterEach
    void clearHold() {
        jdbc.update("DELETE FROM restore_barrier WHERE id = 1");
    }

    private void set(boolean engaged, Instant at) {
        jdbc.update(
                "INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts) VALUES (1, ?, CASE WHEN ? THEN NULL ELSE clock_timestamp() END, '{}')",
                Timestamp.from(at),
                engaged);
    }

    private Tuple state(UUID review) {
        return jdbc.queryForObject(
                "SELECT status, stop_reason FROM review WHERE id = ?",
                (row, number) -> tuple(row.getString(1), row.getString(2)),
                review);
    }
}
