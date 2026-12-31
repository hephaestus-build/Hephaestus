package de.tum.cit.aet.hephaestus.actions.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.actions.adapter.ReviewCommandReplyAdapter;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.EmergencyStops;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ActionOfInactiveWorkspaceTest extends BaseUnitTest {
    private static final long WORKSPACE = 42;
    private static final ActionResult WITHHELD = new ActionResult.Cancelled(ActionStopReason.WORKSPACE_INACTIVE);
    private static final ActionResult SILENCED = new ActionResult.Cancelled(ActionStopReason.SILENCED);
    private static final ActionResult WAITS = new ActionResult.Defer(ActionExecutor.UNTIL_RESUME);

    private static final ActionResult PAUSED = new ActionResult.ToolPaused(ActionExecutor.UNTIL_RESUME);

    private final ActionStore store = mock(ActionStore.class);
    private final Workspaces workspaces = WorkspaceSummaryFixtures.active(WORKSPACE);
    private final EmergencyStops stop = new EmergencyStops();
    private final AtomicBoolean executed = new AtomicBoolean();
    private final AtomicBoolean toolPaused = new AtomicBoolean();

    @BeforeEach
    void answersAsTheStore() {
        lenient().when(store.settle(any(), any(), any())).thenReturn(Optional.empty());
        lenient()
                .when(store.beginWrite(any(), any(), any(), any()))
                .thenAnswer(call -> call.<BooleanSupplier>getArgument(3).getAsBoolean());
    }

    @Test
    void shouldWithholdOrDeferTheActionBeforeItReachesTheProvider() {
        suspend();

        assertThat(run(InactiveWorkspace.WITHHELD, false, this::write)).isEqualTo(WITHHELD);
        assertThat(run(InactiveWorkspace.WAITS, false, this::write)).isEqualTo(WAITS);
        assertThat(executed).isFalse();
    }

    @ParameterizedTest
    @EnumSource(names = "WAITS", mode = EnumSource.Mode.EXCLUDE)
    void shouldReadBackAWriteThatMayHaveStarted(InactiveWorkspace answer) {
        suspend();

        assertThat(run(answer, true, attempt -> new ActionResult.Done("found")))
                .isEqualTo(new ActionResult.Done("found"));
    }

    @Test
    void shouldKeepAWriteThatMayHaveStartedUntilTheResumeWhenTheActionWaits() {
        suspend();

        assertThat(run(InactiveWorkspace.WAITS, true, this::write)).isEqualTo(WAITS);
        assertThat(executed).isFalse();
    }

    @Test
    void shouldRunAndWriteWhenTheAdapterDecides() {
        suspend();

        assertThat(run(InactiveWorkspace.ADAPTER_DECIDES, false, this::write)).isEqualTo(new ActionResult.Done(null));
    }

    @Test
    void shouldRefuseTheWriteWhenTheWorkspaceStopsAfterTheRead() {
        assertThat(run(InactiveWorkspace.WITHHELD, false, this::stopThenWrite)).isEqualTo(WITHHELD);
        resume();
        assertThat(run(InactiveWorkspace.WAITS, false, this::stopThenWrite)).isEqualTo(WAITS);
        assertThat(executed).isFalse();
    }

    /** A readback can have found the first write, so an action that waits must look for it again after the resume. */
    @Test
    void shouldRefuseASecondWriteAfterAReadback() {
        assertThat(run(InactiveWorkspace.WITHHELD, true, this::stopThenWrite)).isEqualTo(WITHHELD);
        resume();
        assertThat(run(InactiveWorkspace.WAITS, true, this::stopThenWrite)).isEqualTo(WAITS);
        assertThat(executed).isFalse();
    }

    @Test
    void shouldNotCallAWorkspaceThatStoppedAFailure() {
        assertThat(run(InactiveWorkspace.WITHHELD, false, attempt -> {
                    suspend();
                    throw new IllegalStateException("no credentials");
                }))
                .isEqualTo(WITHHELD);
        resume();
        assertThat(run(InactiveWorkspace.WAITS, true, attempt -> {
                    suspend();
                    throw new IllegalStateException("no credentials");
                }))
                .as("a started write waits too, and its failure spends no attempt")
                .isEqualTo(WAITS);
    }

    /** Without a started write, each of these results means that the provider has nothing. */
    @Test
    void shouldWithholdAnActionThatReachedNobodyBeforeTheWorkspaceStopped() {
        for (var reachedNobody : List.of(
                new ActionResult.Retry(Duration.ofMinutes(1)),
                new ActionResult.Failed(ActionStopReason.REJECTED),
                new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE))) {
            assertThat(run(InactiveWorkspace.WITHHELD, false, attempt -> suspendAndAnswer(reachedNobody)))
                    .isEqualTo(WITHHELD);
            resume();
            assertThat(run(InactiveWorkspace.WITHHELD, true, attempt -> suspendAndAnswer(reachedNobody)))
                    .as("the readback of a started write keeps its own result")
                    .isEqualTo(reachedNobody);
            resume();
        }
    }

    @Test
    void shouldTreatAMissingWorkspaceAsInactive() {
        when(workspaces.find(WORKSPACE)).thenReturn(Optional.empty());

        assertThat(run(InactiveWorkspace.WITHHELD, false, this::write)).isEqualTo(WITHHELD);
        assertThat(executed).isFalse();
    }

    @Test
    void shouldKeepTheResultOfAWriteThatLeftBeforeTheWorkspaceStopped() {
        assertThat(run(InactiveWorkspace.WITHHELD, false, attempt -> {
                    assertThat(attempt.fence().beginWrite()).isTrue();
                    suspend();
                    return new ActionResult.Reread(Duration.ofMinutes(1));
                }))
                .isEqualTo(new ActionResult.Reread(Duration.ofMinutes(1)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldWaitBeforeItReachesAToolThatItsProviderPaused(boolean writeStarted) {
        toolPaused.set(true);

        assertThat(run(InactiveWorkspace.WITHHELD, writeStarted, this::write)).isEqualTo(PAUSED);
        assertThat(executed).isFalse();

        toolPaused.set(false);
        assertThat(run(InactiveWorkspace.WITHHELD, writeStarted, this::write)).isEqualTo(new ActionResult.Done(null));
    }

    @Test
    void shouldRefuseTheWriteWhenTheProviderPausesTheToolAfterTheRead() {
        assertThat(run(InactiveWorkspace.WITHHELD, false, attempt -> {
                    toolPaused.set(true);
                    return write(attempt);
                }))
                .isEqualTo(PAUSED);
        assertThat(executed).isFalse();
    }

    /** On its last attempt, an action that its adapter abandoned would never run again. */
    @Test
    void shouldKeepWhatTheFenceSawWhenTheStopEndsBeforeTheAttemptReturns() {
        assertThat(run(InactiveWorkspace.WITHHELD, false, attempt -> {
                    toolPaused.set(true);
                    var refused = write(attempt);
                    toolPaused.set(false);
                    return refused;
                }))
                .isEqualTo(PAUSED);
        assertThat(run(InactiveWorkspace.WITHHELD, false, attempt -> {
                    var refused = stopThenWrite(attempt);
                    resume();
                    return refused;
                }))
                .isEqualTo(WITHHELD);
        assertThat(executed).isFalse();
    }

    @Test
    void shouldWaitWhenTheAttemptFailedBecauseTheProviderPausedTheTool() {
        assertThat(run(InactiveWorkspace.WITHHELD, false, attempt -> {
                    toolPaused.set(true);
                    throw new IllegalStateException("suspended");
                }))
                .isEqualTo(PAUSED);
        toolPaused.set(false);
        assertThat(run(InactiveWorkspace.WITHHELD, false, attempt -> {
                    toolPaused.set(true);
                    return new ActionResult.Failed(ActionStopReason.REJECTED);
                }))
                .isEqualTo(PAUSED);
    }

    @Test
    void shouldLetThePauseOfAnAdminDecideBeforeThePauseOfTheProvider() {
        suspend();
        toolPaused.set(true);

        assertThat(run(InactiveWorkspace.WITHHELD, false, this::write)).isEqualTo(WITHHELD);
        assertThat(executed).isFalse();
    }

    @Test
    void shouldSendNothingThatWasRecordedUpToTheEndOfAnEmergencyStop() {
        when(store.recordedBy(any(), any())).thenReturn(true);
        stop.stop();
        assertThat(run(InactiveWorkspace.WITHHELD, false, this::write)).isEqualTo(SILENCED);
        assertThat(run(InactiveWorkspace.WAITS, false, this::write)).isEqualTo(WAITS);
        assertThat(run(InactiveWorkspace.WITHHELD, true, this::write))
                .as("a write that may have started is read back after the stop")
                .isEqualTo(WAITS);

        stop.release();
        assertThat(run(InactiveWorkspace.WITHHELD, false, this::write))
                .as("the end of the stop does not send it")
                .isEqualTo(SILENCED);
        assertThat(executed).isFalse();
        assertThat(run(InactiveWorkspace.WAITS, false, this::write)).isEqualTo(new ActionResult.Done(null));
    }

    @Test
    void shouldSendWhatIsRecordedAfterTheEndOfAnEmergencyStop() {
        when(store.recordedBy(any(), any())).thenReturn(false);
        stop.stop();
        stop.release();

        assertThat(run(InactiveWorkspace.WITHHELD, false, this::write)).isEqualTo(new ActionResult.Done(null));
    }

    private ActionResult write(ActionAttempt attempt) {
        if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
        executed.set(true);
        return new ActionResult.Done(null);
    }

    private ActionResult stopThenWrite(ActionAttempt attempt) {
        suspend();
        return write(attempt);
    }

    private ActionResult suspendAndAnswer(ActionResult result) {
        suspend();
        return result;
    }

    private void suspend() {
        WorkspaceSummaryFixtures.suspend(workspaces, WORKSPACE);
    }

    private void resume() {
        WorkspaceSummaryFixtures.resume(workspaces, WORKSPACE);
    }

    private ActionResult run(
            InactiveWorkspace answer, boolean writeStarted, Function<ActionAttempt, ActionResult> execute) {
        var adapter = new ToolActionAdapter() {
            @Override
            public ActionKind kind() {
                return ReviewCommandReplyAdapter.KIND;
            }

            @Override
            public void holdOwner(ActionRef action) {}

            @Override
            public void ended(ActionEnded ended) {}

            @Override
            public CheckResult check(ActionCheck check) {
                return new CheckResult.Unknown();
            }

            @Override
            public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
                return true;
            }

            @Override
            public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
                return answer;
            }

            @Override
            public boolean toolPaused(@Nullable Long workspaceId, JsonNode payload) {
                return toolPaused.get();
            }

            @Override
            public ActionResult execute(ActionAttempt attempt) {
                return execute.apply(attempt);
            }
        };
        var executor = new ActionExecutor(
                store,
                JsonMapper.builder().build(),
                workspaces,
                ActionTestSupport.adapters(execute),
                new SimpleMeterRegistry(),
                stop);
        return executor.run(
                new ActionStore.Claim(
                        UUID.randomUUID(),
                        WORKSPACE,
                        ReviewCommandReplyAdapter.KIND,
                        "key",
                        "v0:key",
                        "{}",
                        1,
                        7L,
                        writeStarted,
                        writeStarted ? Seen.UNKNOWN : Seen.NOTHING,
                        null,
                        null),
                adapter);
    }
}
