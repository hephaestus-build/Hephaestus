package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mockingDetails;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.ai.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.usage.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.context.commands.emergencystop.EmergencyStopService;
import de.tum.cit.aet.hephaestus.context.commands.silentmode.SilentModeService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/** A restored server starts no review and pays for no model call until an admin releases the emergency stop. */
class RestoredWorkIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    private static final Instant RESTORE_POINT = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private RestoreBarrier barrier;

    @Autowired
    private EmergencyStopService stop;

    @Autowired
    private SilentModeService silentMode;

    @Autowired
    private EmergencyStopReviews running;

    @Autowired
    private RuntimeStarts reviewStarts;

    @Autowired
    private RuntimeClient client;

    @Autowired
    private RuntimePayments payments;

    @Autowired
    private ConversationAdmission conversations;

    @Autowired
    private ReviewRequestTransactions transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private Scenario scenario;
    private long workspace;
    private long person;

    @BeforeEach
    void setUp() {
        // The setup, and the requests of an admin and a member. The restore and the jobs start without an organization.
        data = fixtureSql.asCaller(data);
        admissions = fixtureSql.asCaller(admissions);
        stop = fixtureSql.asCaller(stop);
        conversations = fixtureSql.asCaller(conversations);
        silentMode = fixtureSql.asCaller(silentMode);
        clearRestore();
        SilentModeRows.turnOff(fixtureSql);
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        person = Objects.requireNonNull(scenario.account().getId());
    }

    @AfterEach
    void clearRestore() {
        fixtureRows.update("DELETE FROM restore_barrier WHERE id = 1");
        fixtureRows.update("DELETE FROM emergency_stop WHERE id = 1");
        SilentModeRows.turnOn(fixtureSql);
    }

    @UnboundEntryPoint
    @Test
    void shouldHoldReviewsAndModelCallsAfterARestoreUntilAnAdminReleasesTheStopAndConfirmsTheChecks() {
        var ranInTheBackup = admissions.pending(scenario, Instant.now(), person);
        admissions.running(ranInTheBackup);
        var waiting = data.activeReview(data.onOtherWork(scenario), person, ReviewStatus.QUEUED, Instant.now(), person);
        var run = data.waitingRun(waiting, Instant.now());

        assertThat(barrier.raiseForRestore(RESTORE_POINT)).isPresent();
        runTheJobs();

        assertThat(state(ranInTheBackup.review().getId())).isEqualTo(tuple("CANCELLED", "EMERGENCY_STOP"));
        assertHeld(waiting.getId(), run);

        // Neither the end of silent mode nor a restart with the same hold is a release.
        SilentModeRows.turnOff(fixtureSql);
        assertHeld(waiting.getId(), run);
        assertThat(barrier.raiseForRestore(RESTORE_POINT)).isEmpty();
        assertHeld(waiting.getId(), run);
        assertThatThrownBy(() -> stop.turnOff(person, tag(UUID.randomUUID())))
                .isInstanceOf(PreconditionFailedException.class);
        assertHeld(waiting.getId(), run);

        stop.turnOff(person, tag(Objects.requireNonNull(stop.current().revision())));
        // The restore holds on its own until an admin confirms its checks.
        assertHeld(waiting.getId(), run);
        assertThat(fixtureSql.first().bind().call(() -> ActionTestSupport.confirmBarrier(context)))
                .isTrue();
        runTheJobs();

        assertThat(silentMode.isSilentModeEngaged()).isTrue();
        assertThat(lastStartAttempt(run)).as("the waiting run has its turn").isNotNull();
        assertThat(conversations.refusal(workspace, person)).isNotEqualTo(paused());
        assertThat(state(ranInTheBackup.review().getId()))
                .as("the release does not bring the ended review back")
                .isEqualTo(tuple("CANCELLED", "EMERGENCY_STOP"));
    }

    private void assertHeld(UUID review, UUID run) {
        runTheJobs();
        assertThat(state(review)).isEqualTo(tuple("QUEUED", null));
        assertThat(lastStartAttempt(run)).isNull();
        assertThat(conversations.refusal(workspace, person)).isEqualTo(paused());
        assertThatThrownBy(() -> pay(review, run)).as("a call of a review").hasMessage("paused");
        assertThatThrownBy(() -> pay(null, UUID.randomUUID()))
                .as("a call of a session")
                .hasMessage("paused");
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT count(*) FROM llm_usage_event WHERE workspace_id = ?",
                                Integer.class,
                                workspace))
                .isZero();
        assertThat(mockingDetails(client).getInvocations())
                .noneMatch(call -> call.getMethod().getName().equals("start"));
    }

    /** Each scheduled job once, past the lock that lets only one server run it in a second. */
    private void runTheJobs() {
        ScheduledLocks.free(jdbc, EmergencyStopReviews.class, "endRunning");
        running.endRunning();
        ScheduledLocks.free(jdbc, RuntimeStarts.class, "dispatch");
        reviewStarts.dispatch();
    }

    private void pay(@Nullable UUID review, UUID run) {
        transactions.writeOfWorkspace(
                workspace,
                () -> payments.reserve(
                        new RuntimePayments.Attempt(workspace, review, run, "first", 1, "digest"),
                        new ModelRoute(
                                workspace, 1, UsageFundingSource.WORKSPACE, DataHandlingTier.CLOUD, ModelTarget.NONE),
                        new RuntimePayments.Question("version", "role", 10, false, false, null)));
    }

    private static Optional<ConversationRefusal> paused() {
        return Optional.of(ConversationRefusal.PAUSED);
    }

    private static EntityTagPrecondition tag(UUID revision) {
        return EntityTagPrecondition.parse("\"" + revision + "\"");
    }

    private @Nullable Instant lastStartAttempt(UUID run) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT last_start_attempt_at FROM review_assignment WHERE run_id = ?",
                        (row, number) -> {
                            var at = row.getTimestamp(1);
                            return at == null ? null : at.toInstant();
                        },
                        run);
    }

    private Tuple state(UUID review) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT status, stop_reason FROM review WHERE id = ?",
                        (row, number) -> tuple(row.getString(1), row.getString(2)),
                        review);
    }
}
