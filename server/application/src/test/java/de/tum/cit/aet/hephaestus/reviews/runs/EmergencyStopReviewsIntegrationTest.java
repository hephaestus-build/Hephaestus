package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnosticAspect;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** What an emergency stop ends, what it keeps, and what a release does not bring back. */
class EmergencyStopReviewsIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private EmergencyStop stop;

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

    private EmergencyStopReviews emergency;
    private Scenario scenario;
    private long person;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM emergency_stop WHERE id = 1");
        scenario = data.scenario();
        person = Objects.requireNonNull(scenario.account().getId());
        var schedule = new AspectJProxyFactory(new EmergencyStopReviews(stop, reviews, termination, transactions));
        schedule.setProxyTargetClass(true);
        schedule.addAspect(organizationJobs);
        schedule.addAspect(WorkspaceAgnosticAspect.class);
        emergency = schedule.getProxy();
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

        emergency.endRunning();

        assertThat(state(withCheck.review().getId())).isEqualTo(tuple("CANCELLED", "EMERGENCY_STOP"));
        assertThat(state(elsewhere.review().getId())).isEqualTo(tuple("CANCELLED", "EMERGENCY_STOP"));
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

        emergency.endRunning();
        emergency.endRunning();

        assertThat(state(before.review().getId())).isEqualTo(tuple("CANCELLED", "EMERGENCY_STOP"));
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

        emergency.endRunning();

        assertThat(state(same.review().getId())).isEqualTo(tuple("CANCELLED", "EMERGENCY_STOP"));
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

    private void set(boolean engaged, Instant at) {
        jdbc.update(
                "INSERT INTO emergency_stop (id, engaged, stopped_at) VALUES (1, ?, ?)", engaged, Timestamp.from(at));
    }

    private Tuple state(UUID review) {
        return jdbc.queryForObject(
                "SELECT status, stop_reason FROM review WHERE id = ?",
                (row, number) -> tuple(row.getString(1), row.getString(2)),
                review);
    }
}
