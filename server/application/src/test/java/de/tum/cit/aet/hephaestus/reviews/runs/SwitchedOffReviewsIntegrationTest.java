package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** What the Reviews switch of an organization ends, what it keeps, and what does not go on afterwards. */
class SwitchedOffReviewsIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ReviewPermission permission;

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ReviewTermination termination;

    @Autowired
    private ReviewRequestTransactions transactions;

    @Autowired
    private TransactionTemplate workspaceTransaction;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private SwitchedOffReviews switchedOff;
    private Scenario scenario;
    private long person;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        person = Objects.requireNonNull(scenario.account().getId());
        switchedOff =
                new SwitchedOffReviews(permission, workspaces, reviews, termination, transactions, Clock.systemUTC());
        data = fixtureSql.asCaller(data);
        admissions = fixtureSql.asCaller(admissions);
    }

    /** Every other test of this database has Reviews on. */
    @AfterEach
    void neverOff() {
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM review_organization");
    }

    @UnboundEntryPoint
    @Test
    void shouldEndTheWaitingAndTheRunningReviewsOfEveryWorkspaceAndKeepTheirResults() {
        var withCheck = running(scenario);
        admissions.admit(withCheck, admissions.candidate(withCheck, CheckOutcome.NOT_MET));
        var elsewhere = running(data.inAnotherWorkspace(scenario));
        data.ask(elsewhere.review(), ReviewIntegrationData.WORKFLOW);
        var queued = queued();
        set(false);

        end();

        for (var review : List.of(withCheck.review().getId(), elsewhere.review().getId(), queued))
            assertThat(state(review)).isEqualTo(tuple("CANCELLED", "PRACTICES_DISABLED"));
        assertThat(data.workflows(elsewhere.review()))
                .as("not a failure, and not owed")
                .containsExactly("reviewed-work WITHHELD PRACTICES_DISABLED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_check WHERE review_id = ?",
                        Integer.class,
                        withCheck.review().getId()))
                .isOne();
        assertThatThrownBy(() -> admissions.admit(elsewhere, admissions.candidate(elsewhere, CheckOutcome.NOT_MET)))
                .as("a late answer")
                .isInstanceOf(IllegalArgumentException.class);
        long workspace = Objects.requireNonNull(scenario.workspace().getId());
        boolean waits = fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace)
                        .call(() -> Objects.requireNonNull(
                                workspaceTransaction.execute(status -> reviews.existsRequestSince(
                                        workspace, scenario.item().getId(), Instant.EPOCH)))));
        assertThat(waits).as("the person does not wait to ask again").isFalse();
    }

    /** An admin can turn Reviews on again before the reviews ended. */
    @UnboundEntryPoint
    @Test
    void shouldEndOnlyTheReviewsFromBeforeTheChangeWhenReviewsAreOnAgain() {
        var before = running(scenario);
        set(false);
        set(true);
        var after = running(data.onOtherWork(scenario));

        end();
        end();

        assertThat(state(before.review().getId())).isEqualTo(tuple("CANCELLED", "PRACTICES_DISABLED"));
        assertThat(state(after.review().getId())).isEqualTo(tuple("RUNNING", null));
    }

    /** One run of the job, in the organization and in no workspace. */
    private void end() {
        fixtureSql.anotherCaller(() -> {
            switchedOff.end();
            return true;
        });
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

    private static void set(boolean enabled) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO review_organization AS o (organization_id, enabled, off_count, off_at)
                SELECT id, ?, 1, clock_timestamp() FROM organization WHERE first_organization
                ON CONFLICT (organization_id) DO UPDATE SET enabled = EXCLUDED.enabled
                """, enabled);
    }

    private Tuple state(UUID review) {
        return jdbc.queryForObject(
                "SELECT status, stop_reason FROM review WHERE id = ?",
                (row, number) -> tuple(row.getString(1), row.getString(2)),
                review);
    }
}
