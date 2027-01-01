package de.tum.cit.aet.hephaestus.context.commands.declared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionEnded;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.Wanted;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.StampIntegration.StampTool;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** What one attempt of a declared action does with the setting, the tool, the fence and an earlier write. */
@Tag("unit")
class DeclaredActionAdapterTest {
    private static final long WORKSPACE = 3L;
    private static final String DELIVERY_KEY = "act:v1:0123456789012345678901234567890123456789";

    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final StampTool tool = new StampTool();
    private final ActionSettings settings = mock(ActionSettings.class);
    private final ToolActionStore store = mock(ToolActionStore.class);
    private final ConnectionLocks connections = mock(ConnectionLocks.class);
    private final OutboundEgressGuard egress = mock(OutboundEgressGuard.class);
    private final SilentModeQuery silentMode = mock(SilentModeQuery.class);
    private DeclaredActionCatalog catalog;
    private DeclaredActionAdapter stamp;
    private DeclaredActionAdapter unstamp;
    private boolean fenceAccepts = true;
    private boolean fenceBreaks;
    private int fenceAsked;

    @BeforeEach
    void setUp() {
        catalog = new DeclaredActionCatalog(List.of(StampIntegration.actions(tool)));
        stamp = adapter(StampIntegration.STAMP);
        unstamp = adapter(StampIntegration.UNSTAMP);
        when(settings.enabled(anyLong(), any(), any())).thenReturn(true);
        when(egress.deliveryAllowed(anyString())).thenReturn(true);
    }

    @Test
    void shouldWriteOnceBehindTheFenceAndReportTheNativeId() {
        assertThat(stamp.execute(attempt(stampPayload(false), false, false)))
                .isEqualTo(new ActionResult.Done("stamp-1"));

        assertThat(fenceAsked).isEqualTo(1);
        assertThat(tool.stamps).containsEntry(DELIVERY_KEY, "stamp-1");
    }

    @Test
    void shouldNotWriteWhenTheFenceRefuses() {
        fenceAccepts = false;

        assertThat(stamp.execute(attempt(stampPayload(false), false, false))).isEqualTo(new ActionResult.Abandoned());

        assertThat(tool.writes).hasValue(0);
    }

    @Test
    void shouldTryLaterWithoutSpendingAnAttemptWhenNobodyCanDecideTheStart() {
        fenceBreaks = true;

        assertThat(stamp.execute(attempt(stampPayload(false), false, false)))
                .isEqualTo(new ActionResult.NotWritten(Duration.ofMinutes(1)));

        assertThat(tool.writes).hasValue(0);
        verify(store, never()).note(anyLong(), anyString(), anyString());
    }

    @Test
    void shouldPublishNothingAndTryLaterWhenNobodyCanDecideThePublication() {
        tool.prepares = true;
        when(store.mayPublish(WORKSPACE, "k")).thenThrow(new IllegalStateException("The workspace is changing now"));

        assertThat(stamp.execute(attempt(stampPayload(false), false, false)))
                .isEqualTo(new ActionResult.NotWritten(Duration.ofMinutes(1)));

        assertThat(tool.writes).hasValue(0);
        verify(store, never()).note(anyLong(), anyString(), anyString());
    }

    @Test
    void shouldWaitAndNotAskTheFenceWhileDeliveryIsHeld() {
        when(egress.deliveryAllowed(anyString())).thenReturn(false);

        assertThat(stamp.execute(attempt(stampPayload(false), false, false))).isInstanceOf(ActionResult.Defer.class);

        assertThat(fenceAsked).isZero();
        assertThat(tool.writes).hasValue(0);
    }

    @Test
    void shouldEndWhatSilentModeHoldsBackAndLetOnlyATakeBackWait() {
        when(egress.deliveryAllowed(anyString())).thenReturn(false);
        when(silentMode.isSilentModeEngaged()).thenReturn(true);

        assertThat(stamp.execute(attempt(stampPayload(false), false, false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.SILENCED));
        assertThat(stamp.execute(attempt(stampPayload(true), false, false))).isInstanceOf(ActionResult.Defer.class);
        assertThat(tool.writes).hasValue(0);
    }

    @Test
    void shouldKeepANativeIdOnTheRowWhenTheOutboxCannotHoldIt() {
        String many = "parts " + "n0=1".repeat(300);
        tool.stamps.put(DELIVERY_KEY, many);

        assertThat(stamp.execute(attempt(stampPayload(false), true, false))).isEqualTo(new ActionResult.Done(null));

        assertThat(stamp.check(check(stampPayload(false), true))).isEqualTo(new CheckResult.Found(null));
        verify(store, times(2)).wrote(WORKSPACE, "k", many);
    }

    @Test
    void shouldLookForAnEarlierWriteOnlyWhenDeliveryGoesAgain() {
        tool.stamps.put(DELIVERY_KEY, "stamp-1");
        when(egress.deliveryAllowed(anyString())).thenReturn(false);
        when(silentMode.isSilentModeEngaged()).thenReturn(true);

        assertThat(stamp.execute(attempt(stampPayload(false), true, false))).isInstanceOf(ActionResult.Defer.class);
    }

    @Test
    void shouldCountATryThatLeftNothingAndEndWhatTheWorkNoLongerFits() {
        tool.answers = new ActionPerformer.Performed.Again(Duration.ofMinutes(1), "A note was refused.");
        assertThat(stamp.execute(attempt(stampPayload(false), false, false)))
                .isEqualTo(new ActionResult.Retry(Duration.ofMinutes(1)));
        verify(store).note(WORKSPACE, "k", "A note was refused.");

        tool.answers = new ActionPerformer.Performed.NotWanted("The work moved on.");
        assertThat(stamp.execute(attempt(stampPayload(false), false, false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        verify(store).note(WORKSPACE, "k", "The work moved on.");
    }

    @Test
    void shouldEndWithoutAWriteAndKeepTheReasonWhenTheWorkspaceSwitchedTheActionOff() {
        when(settings.enabled(anyLong(), any(), any())).thenReturn(false);

        assertThat(stamp.execute(attempt(stampPayload(false), false, false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));

        verify(store).note(WORKSPACE, "k", "The workspace switched the action off.");
        assertThat(fenceAsked).isZero();
    }

    @Test
    void shouldNotAskTheSettingForAnActionThatTheServerAsked() {
        when(settings.enabled(anyLong(), any(), any())).thenReturn(false);

        assertThat(stamp.execute(attempt(stampPayload(true), false, false)))
                .isEqualTo(new ActionResult.Done("stamp-1"));
    }

    @Test
    void shouldEndWithoutAWriteAndKeepTheReasonOfTheToolWhenItNoLongerAllowsTheAction() {
        tool.forbids = "The widget is locked.";

        assertThat(stamp.execute(attempt(stampPayload(false), false, false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));

        verify(store).note(WORKSPACE, "k", "The widget is locked.");
        assertThat(tool.writes).hasValue(0);
    }

    @Test
    void shouldReportTheRefusalOfTheToolAsFailedWithItsReason() {
        tool.refuses = "The widget is full.";

        assertThat(stamp.execute(attempt(stampPayload(false), false, false)))
                .isEqualTo(new ActionResult.Failed(ActionStopReason.REJECTED));

        verify(store).note(WORKSPACE, "k", "The widget is full.");
    }

    @Test
    void shouldReadAgainLaterWhenTheAnswerOfTheToolWasLost() {
        tool.losesAnswer = true;

        assertThat(stamp.execute(attempt(stampPayload(false), false, false))).isInstanceOf(ActionResult.Reread.class);
    }

    @Test
    void shouldConfirmAnEarlierWriteByItsKeyAndNotWriteAgain() {
        tool.stamps.put(DELIVERY_KEY, "stamp-9");

        assertThat(stamp.execute(attempt(stampPayload(false), true, false)))
                .isEqualTo(new ActionResult.Done("stamp-9"));

        assertThat(tool.writes).hasValue(0);
        assertThat(fenceAsked).isZero();
        verify(settings, never()).enabled(anyLong(), any(), any());
    }

    @Test
    void shouldNeverWriteAgainOnItsOwnWhenAStartedWriteIsNotFound() {
        assertThat(stamp.execute(attempt(stampPayload(false), true, false))).isInstanceOf(ActionResult.Absent.class);

        assertThat(tool.writes).hasValue(0);
    }

    @Test
    void shouldLookFirstForANewRevisionAndWriteWhenNothingIsThere() {
        assertThat(stamp.execute(attempt(stampPayload(false), false, true)))
                .isEqualTo(new ActionResult.Done("stamp-1"));
    }

    @Test
    void shouldProveARestoredActionByAReadOfTheToolOnly() {
        assertThat(stamp.check(check(stampPayload(false), true)))
                .as("a person can delete a stamp, so its absence after a write proves nothing")
                .isEqualTo(new CheckResult.Unprovable("not-found-after-write"));
        assertThat(stamp.check(check(stampPayload(false), false))).isEqualTo(new CheckResult.Absent());
        tool.stamps.put(DELIVERY_KEY, "stamp-4");
        assertThat(stamp.check(check(stampPayload(false), true))).isEqualTo(new CheckResult.Found("stamp-4"));
        assertThat(tool.writes).hasValue(0);
        assertThat(unstamp.check(check(unstampPayload("stamp-4"), true)))
                .as("a state that a complete read does not find was not set")
                .isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldGiveTheEndOfTheOutboxActionToTheRowUnderTheProposedKey() {
        stamp.ended(ended(ActionState.DONE, ActionStopReason.COMPLETED, "stamp-1"));
        stamp.ended(ended(ActionState.CANCELLED, ActionStopReason.EXPIRED, null));
        stamp.ended(ended(ActionState.UNCERTAIN, ActionStopReason.WRITE_UNCONFIRMED, null));
        stamp.ended(ended(ActionState.FAILED, ActionStopReason.REJECTED, null));

        verify(store).end(eq(WORKSPACE), eq("k"), eq(ActionOutcome.CONFIRMED), eq("stamp-1"), anyString());
        verify(store).end(WORKSPACE, "k", ActionOutcome.NOT_ATTEMPTED, null, "The action was no longer timely.");
        verify(store)
                .end(
                        WORKSPACE,
                        "k",
                        ActionOutcome.UNCERTAIN,
                        null,
                        "The action may have reached the tool, and nobody could prove its outcome.");
        verify(store).end(WORKSPACE, "k", ActionOutcome.FAILED, null, "The tool refused the action.");
    }

    private DeclaredActionAdapter adapter(ActionName name) {
        ActionKind kind = Objects.requireNonNull(catalog.kinds().get(name));
        return new DeclaredActionAdapter(kind, catalog, settings, store, connections, egress, silentMode, mapper);
    }

    private JsonNode stampPayload(boolean serverAsked) {
        return mapper.valueToTree(new DeclaredActionAdapter.Payload(
                "k",
                "QUILLROOM",
                7L,
                "fixture.widget",
                "widget-1",
                Account.APP,
                null,
                mapper.valueToTree(Map.of("text", "Seen")),
                Map.of("text", "record of Seen"),
                serverAsked));
    }

    private JsonNode unstampPayload(String stampId) {
        return mapper.valueToTree(new DeclaredActionAdapter.Payload(
                "k",
                "QUILLROOM",
                7L,
                "fixture.widget",
                "widget-1",
                Account.APP,
                null,
                mapper.valueToTree(Map.of("stamp", stampId)),
                Map.of(),
                false));
    }

    private ActionAttempt attempt(JsonNode payload, boolean writeStarted, boolean lookFirst) {
        return new ActionAttempt(
                UUID.randomUUID(),
                WORKSPACE,
                stamp.kind(),
                DeclaredActionAdapter.idempotencyKey(WORKSPACE, "k"),
                DELIVERY_KEY,
                payload,
                1,
                1L,
                writeStarted,
                lookFirst,
                null,
                proof -> {
                    fenceAsked++;
                    if (fenceBreaks) throw new IllegalStateException("The workspace is changing now");
                    return fenceAccepts && proof.getAsBoolean();
                },
                null);
    }

    private ActionCheck check(JsonNode payload, boolean mayHaveWritten) {
        return new ActionCheck(
                UUID.randomUUID(),
                WORKSPACE,
                stamp.kind(),
                DeclaredActionAdapter.idempotencyKey(WORKSPACE, "k"),
                DELIVERY_KEY,
                payload,
                null,
                null,
                Instant.EPOCH,
                mayHaveWritten);
    }

    private ActionEnded ended(ActionState state, ActionStopReason reason, @Nullable String readbackRef) {
        return new ActionEnded(
                UUID.randomUUID(),
                WORKSPACE,
                stamp.kind(),
                DeclaredActionAdapter.idempotencyKey(WORKSPACE, "k"),
                Wanted.PRESENT,
                state,
                reason,
                readbackRef,
                null,
                false);
    }
}
