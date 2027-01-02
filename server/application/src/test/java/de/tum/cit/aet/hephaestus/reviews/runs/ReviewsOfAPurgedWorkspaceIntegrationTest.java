package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.notifications.delivery.NotificationRedeliveryJob;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.DuePublications;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.core.EventPublicationRegistry;
import org.springframework.test.util.AopTestUtils;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A purge does not wait for the reviews of the workspace. It ends them, and nothing of them is stored, bought, started
 * or sent afterwards, also while the engine has not confirmed yet that it erased their runs. The reviews of another
 * workspace go on.
 */
class ReviewsOfAPurgedWorkspaceIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    /** What follows from a review and names no review of its own. */
    private static final List<String> FOLLOWS = List.of("review_check", "problem", "feedback", "agent_action");

    /** How the first erase command of a run ends. */
    enum FirstCommand {
        CONFIRMED,
        REFUSED,
        /** The server stops during the call, so nobody records how it ended. */
        SERVER_STOPPED
    }

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ReviewOperations operations;

    @Autowired
    private RuntimeStarts starts;

    @Autowired
    private RunAuthority authority;

    @Autowired
    private RuntimeClient engine;

    @Autowired
    private EventPublicationRegistry publications;

    @Autowired
    private FailedEventPublications failedPublications;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private ObjectMapper json;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private Scenario scenario;
    private long workspace;
    private long person;
    private ReviewAdmissionData.Pending elsewhere;

    @BeforeEach
    void setUp() {
        data = fixtureSql.asCaller(data);
        lifecycle = fixtureSql.asCaller(lifecycle);
        admissions = fixtureSql.asCaller(admissions);
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        person = Objects.requireNonNull(scenario.account().getId());
        elsewhere = running(data.inAnotherWorkspace(scenario));
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource
    void shouldEndARunningReviewAndTakeNothingOfItAfterThePurge(FirstCommand first) {
        var running = running(scenario);
        admissions.admit(running, admissions.candidate(running, CheckOutcome.NOT_MET));
        var run = runOf(running.review());
        data.openCall(running.review());
        var binding = RuntimeBinding.of(running.review(), run);
        UUID billed = called(() -> authority.settle(binding, review -> review));
        assertThat(billed)
                .as("the server takes a bill of the run")
                .isEqualTo(running.review().getId());

        purge(running.review(), run, first);

        // The engine can work on until it hears of the erasure.
        assertNothingComesBack(running, binding);
        if (first != FirstCommand.CONFIRMED) {
            repeatTheCommand(running.review(), run);
            assertNothingComesBack(running, binding);
        }
        assertElsewhereGoesOn();
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource
    void shouldEndAQueuedReviewAndNeverStartItAfterThePurge(FirstCommand first) {
        var queued = data.activeReview(scenario, person, ReviewStatus.QUEUED, Instant.now(), person);
        var run = data.waitingRun(queued, Instant.now());

        purge(queued, run, first);

        assertNothingStarts(run);
        if (first != FirstCommand.CONFIRMED) {
            repeatTheCommand(queued, run);
            assertNothingStarts(run);
        }
        assertElsewhereGoesOn();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepNoResultThatIsStoredWhileThePurgeRuns(boolean purgeFirst) {
        var running = running(scenario);
        var purge = Tx.stopping(
                () -> {
                    purge();
                    return true;
                },
                "SELECT id FROM review WHERE workspace_id=");
        var store = Tx.stopping(() -> stored(running), "insert into review_check (");

        boolean stored;
        if (purgeFirst) {
            var outcome = meetings.meet(purge, Tx.running(store.work()));
            assertThat(outcome.secondWaited()).isTrue();
            stored = outcome.second();
        } else {
            var outcome = meetings.meet(store, Tx.running(purge.work()));
            assertThat(outcome.secondWaited()).isTrue();
            stored = outcome.first();
        }

        assertThat(stored).isEqualTo(!purgeFirst);
        assertNothingIsLeft();
        assertElsewhereGoesOn();
    }

    /** Whether the review took the check. */
    private boolean stored(ReviewAdmissionData.Pending review) {
        try {
            admissions.admit(review, admissions.candidate(review, CheckOutcome.NOT_MET));
            return true;
        } catch (NoSuchElementException gone) {
            return false;
        }
    }

    private void purge() {
        purgeIdle(lifecycle, scenario.workspace().getWorkspaceSlug());
    }

    private ReviewAdmissionData.Pending running(Scenario of) {
        var pending = admissions.pending(of, Instant.now(), of.account().getId());
        admissions.running(pending);
        return pending;
    }

    private UUID runOf(Review review) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT run_id FROM review_assignment WHERE review_id=?", UUID.class, review.getId()));
    }

    /** Purges the workspace while the engine answers the erase command as {@code first} says, and then confirms it. */
    private void purge(Review review, UUID run, FirstCommand first) {
        var erased = SharedTestDoubles.runtimeState("absent");
        var answer = switch (first) {
            case CONFIRMED -> doReturn(erased);
            case REFUSED -> doReturn(SharedTestDoubles.runtimeRefusal("unavailable"), erased);
            case SERVER_STOPPED ->
                doThrow(new ResourceAccessException("The server stops")).doReturn(erased);
        };
        eraseCommand(answer.when(engine), review, run);

        purge();

        eraseCommand(verify(engine), review, run);
        assertThat(commands(run)).hasSize(first == FirstCommand.CONFIRMED ? 0 : 1);
        // A process that stops leaves its publication as it was during the call.
        if (first == FirstCommand.SERVER_STOPPED)
            owner.update(
                    "UPDATE event_publication SET status='PROCESSING' WHERE id=?",
                    commands(run).getFirst());
    }

    /** What the server does after its next start, or once the wait after a failed command is over. */
    private void repeatTheCommand(Review review, UUID run) {
        DuePublications.age(owner, RuntimeControls.Command.class);
        publications.markStalePublicationsFailed(status -> Duration.ofMinutes(15));
        // The schedule runs the job once in each organization.
        fixtureSql.first().bind().run(() -> new NotificationRedeliveryJob(failedPublications).resubmitFailed());

        eraseCommand(verify(engine, times(2)), review, run);
        assertThat(commands(run)).isEmpty();
    }

    private void eraseCommand(RuntimeClient to, Review review, UUID run) {
        to.control(workspace, run, "system", 1, review.getAudience().name(), true);
    }

    /** The erase commands of the run that the engine has not confirmed. */
    private List<UUID> commands(UUID run) {
        return owner
                .queryForList(
                        "SELECT id FROM event_publication WHERE event_type=? AND serialized_event LIKE ?",
                        UUID.class,
                        RuntimeControls.Command.class.getName(),
                        "%" + run + "%")
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private void assertNothingComesBack(ReviewAdmissionData.Pending review, RuntimeBinding binding) {
        assertNothingIsLeft();
        for (var late : lateWrites(review.review(), binding.run()).entrySet())
            assertThatThrownBy(() -> called(() -> operations.invoke(binding, late.getKey(), late.getValue())))
                    .as(late.getKey())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("denied");
        assertThatThrownBy(() -> admissions.admit(review, admissions.candidate(review, CheckOutcome.NOT_MET)))
                .as("the check itself")
                .isInstanceOf(NoSuchElementException.class);
        assertNothingIsLeft();
        // The call that was open counts once, at the most that it can cost.
        assertThat(calls()).containsExactly("SETTLED 0.25");
    }

    /** As an entry point of production does, in the organization and the workspace of its call. */
    private <T> T called(Supplier<T> call) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace).call(call::get));
    }

    private void assertNothingStarts(UUID run) {
        assertNothingIsLeft();
        var jobs = AopTestUtils.<RuntimeStarts>getUltimateTargetObject(starts);
        ScheduledLocks.free(owner, RuntimeStarts.class, "dispatch");
        fixtureSql.first().bind().run(jobs::dispatch);
        // A start that read the queue before the purge.
        fixtureSql.first().bind().run(() -> jobs.start(workspace, run));
        verify(engine, never()).start(eq(workspace), anyString(), anyString(), anyLong(), anyString(), any());
        assertNothingIsLeft();
        assertThat(calls()).isEmpty();
    }

    private void assertNothingIsLeft() {
        var tables = new TreeSet<>(FOLLOWS);
        // The ledger keeps the cost of a call, and the row of a copy says that the bucket still has to delete it.
        tables.addAll(owner.queryForList("""
                SELECT DISTINCT c.table_name FROM information_schema.columns c
                  JOIN information_schema.columns w USING (table_schema, table_name)
                  JOIN information_schema.tables t USING (table_schema, table_name)
                 WHERE c.table_schema='public' AND t.table_type='BASE TABLE' AND w.column_name='workspace_id'
                   AND c.column_name IN ('review_id','run_id','check_id')
                   AND c.table_name NOT IN ('llm_usage_event','artifact')
                """, String.class));
        assertThat(tables)
                .contains("review_assignment", "review_target", "run_event")
                .allSatisfy(table -> assertThat(owner.queryForObject(
                                "SELECT count(*) FROM " + table + " WHERE workspace_id=?", Long.class, workspace))
                        .as(table)
                        .isZero());
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM artifact WHERE workspace_id=? AND state IN ('pending','ready')",
                        Long.class,
                        workspace))
                .as("the copies in the bucket")
                .isZero();
    }

    private List<String> calls() {
        return owner
                .queryForList(
                        "SELECT call_state || ' ' || round(cost_bound_usd, 2) FROM llm_usage_event WHERE workspace_id=?",
                        String.class,
                        workspace)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private void assertElsewhereGoesOn() {
        assertThat(owner.queryForObject(
                        "SELECT status FROM review WHERE id=?",
                        String.class,
                        elsewhere.review().getId()))
                .isEqualTo("RUNNING");
        assertThat(stored(elsewhere)).isTrue();
    }

    /** What a run sends to be stored or paid. */
    private Map<String, JsonNode> lateWrites(Review review, UUID run) {
        String digest = "a".repeat(64);
        String of = "\"owner\":{\"kind\":\"run\",\"id\":\"%s\"}".formatted(run);
        String call = of + ",\"call\":\"late\",\"attempt\":1,\"inputDigest\":\"" + digest + "\"";
        return Map.of(
                "reserve", json.readTree("{" + call + ",\"role\":\"check\",\"maxInput\":10}"),
                "dispatch", json.readTree("{" + call + ",\"lease\":\"late\"}"),
                "settle",
                        json.readTree(
                                "{" + call + ",\"lease\":\"late\",\"end\":\"failed\",\"reason\":\"UNAVAILABLE\"}"),
                "record",
                        json.readTree("{\"run\":\"%s\",\"position\":1,\"kind\":\"end\",\"state\":\"finished\"}"
                                .formatted(run)),
                "detail",
                        json.readTree("{%s,\"id\":\"%s\",\"digest\":\"%s\",\"part\":1,\"parts\":1,\"text\":\"late\"}"
                                .formatted(of, digest, digest)),
                "close", json.readTree("""
                        {"review":"%s","run":"%s","version":{},"pin":{},"target":"%s","kind":"unchecked",
                         "reason":"WORKFLOW_FAILED","coverage":
                            [{"step":"check","receipts":[],"read":[],"presented":[],"omitted":[]}]}
                        """.formatted(review.getId(), run, UUID.randomUUID())));
    }
}
