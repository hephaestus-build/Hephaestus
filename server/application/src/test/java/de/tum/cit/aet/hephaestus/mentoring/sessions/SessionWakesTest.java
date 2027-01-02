package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.QuestionMeters;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveryFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWoken;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SessionWakesTest {
    private final JsonMapper json = new JsonMapper();
    private final RuntimeClient runtime = mock(RuntimeClient.class);
    private final PersonalSessionAbsorption absorption = mock(PersonalSessionAbsorption.class);
    private final SessionRecordRepository sessions = mock(SessionRecordRepository.class);
    private final Members members = mock(Members.class);
    private final Removals removals = mock(Removals.class);
    private final WorkspaceLocks workspaces = mock(WorkspaceLocks.class);
    private final SessionDeliveries deliveries = spy(SessionDeliveryFixtures.deliveries(json));
    private final AnotherLook reviews = mock();
    private final QuestionMeters meters = mock();
    private final SessionWakes wakes = new SessionWakes(
            runtime,
            absorption,
            members,
            workspaces,
            removals,
            sessions,
            mock(OwnerScope.class),
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            Clock.systemUTC(),
            deliveries,
            reviews,
            meters);

    @BeforeEach
    void open() {
        when(workspaces.holdActive(11)).thenReturn(true);
        when(removals.holdForAccount(7, Removals.AccountWrite.CONTENT)).thenReturn(true);
        when(members.tryHold(11, 7)).thenReturn(WorkspaceLocks.Hold.ACTIVE);
    }

    private SessionWoken objection() {
        var wake = SessionWoken.from(11, "shared:4", "inbox:1", Instant.EPOCH, 4L);
        var input = json.createObjectNode()
                .put("effect", "RECHECK")
                .put("item", "4")
                .put("version", "head")
                .put("thread", "t")
                .put("message", "reply");
        input.putArray("findings")
                .addObject()
                .put("finding", "f1")
                .put("check", "c1")
                .put("version", "before");
        doReturn(Optional.of(input)).when(deliveries).load(wake);
        doReturn(true).when(deliveries).decided(eq(11L), eq(4L), eq(wake.id()), any());
        return wake;
    }

    @Test
    void shouldLeaveTheObjectionPendingOnAnOutageAndEndItIfAccessIsLost() {
        var wake = objection();
        var outage = new IllegalStateException("database unavailable");
        when(reviews.request(any(), any())).thenThrow(outage).thenThrow(new SecurityException());
        assertThatThrownBy(() -> wakes.wake(wake)).hasCause(outage);
        verify(deliveries, never()).decided(eq(11L), eq(4L), eq(wake.id()), any());

        wakes.wake(wake);
        verify(deliveries).decided(eq(11L), eq(4L), eq(wake.id()), any());
        verifyNoInteractions(runtime);
    }

    @Test
    void rechecksTheExactFindingWithTheOriginalCause() {
        var wake = objection();
        doReturn(true).when(deliveries).holdsObjection(wake, 4);
        when(reviews.request(any(), any())).thenAnswer(call -> {
            assertThat(OrganizationJobs.currentWorkspace()).contains(11L);
            var look = call.getArgument(0, AnotherLook.Look.class);
            assertThat(look.root()).isEqualTo(wake.cause());
            assertThat(look.key()).isEqualTo(wake.id().toString());
            assertThat(look.revision()).isEqualTo(new AnotherLook.Revision.Observed(new ProviderVersion("head")));
            assertThat(look.question()).contains("reply", "f1", "c1", "before");
            assertThat(call.getArgument(1, BooleanSupplier.class).getAsBoolean())
                    .isTrue();
            return new AnotherLook.Answer.Asked(UUID.randomUUID());
        });
        wakes.wake(wake);
        verify(deliveries).decided(eq(11L), eq(4L), eq(wake.id()), any());
        verify(meters).ended(QuestionMeters.Outcome.REVIEW, null);
        verifyNoInteractions(runtime);
    }

    private void removed(SessionWoken wake) {
        var input = json.createObjectNode()
                .put("kind", "wake")
                .put("effect", "NOTE")
                .put("item", "4")
                .put("removed", true);
        doReturn(Optional.of(input)).when(deliveries).load(wake);
    }

    /** People talk in the channel, and a review writes under the item. Both can have read the deleted words. */
    @Test
    void tellsEverySessionThatCanHoldTheWordsOfADeletedMessage() {
        answer("{\"ok\":true,\"value\":{\"position\":1}}");
        var wake = SessionWoken.from(11, "shared:11/3/T1/C1", "inbox:1", Instant.EPOCH, 4L);
        removed(wake);
        when(sessions.existsByWorkspaceIdAndAddress(eq(11L), any())).thenReturn(true);
        wakes.wake(wake);
        var bodies = ArgumentCaptor.forClass(JsonNode.class);
        var owners = ArgumentCaptor.forClass(String.class);
        verify(runtime, times(2)).post(eq("event"), eq(11L), owners.capture(), eq("system"), any(), bodies.capture());
        assertThat(owners.getAllValues()).containsExactly("session:shared:11/3/T1/C1", "session:shared:4");
        assertThat(bodies.getAllValues().getLast().at("/to").asString()).isEqualTo("shared:4");
    }

    @Test
    void tellsTheSharedSessionOnceWhenTheDeletedMessageWasWrittenForIt() {
        answer("{\"ok\":true,\"value\":{\"position\":1}}");
        var wake = SessionWoken.from(11, "shared:4", "inbox:1", Instant.EPOCH, 4L);
        removed(wake);
        when(sessions.existsByWorkspaceIdAndAddress(eq(11L), any())).thenReturn(true);
        wakes.wake(wake);
        verify(runtime, times(1)).post(any(), anyLong(), any(), any(), any(), any());
    }

    @Test
    void tellsTheSharedSessionNothingWhenNoMessageWasDeleted() {
        answer("{\"ok\":true,\"value\":{\"position\":1}}");
        var wake = SessionWoken.from(11, "shared:11/3/T1/C1", "inbox:1", Instant.EPOCH, 4L);
        var input = json.createObjectNode()
                .put("kind", "wake")
                .put("effect", "TURN")
                .put("item", "4");
        doReturn(Optional.of(input)).when(deliveries).load(wake);
        when(sessions.existsByWorkspaceIdAndAddress(eq(11L), any())).thenReturn(true);
        wakes.wake(wake);
        verify(runtime, times(1)).post(any(), anyLong(), any(), any(), any(), any());
        verify(runtime).post(eq("event"), eq(11L), eq("session:shared:11/3/T1/C1"), eq("system"), any(), any());
    }

    @Test
    void makesNoStoreForAPlaceWhereHephaestusNeverTalked() {
        var wake = SessionWoken.from(11, "shared:11/3/T1/C1", "inbox:1", Instant.EPOCH, 4L);
        removed(wake);
        wakes.wake(wake);
        verifyNoInteractions(runtime);
        verify(sessions, never()).record(any(), anyLong(), any(), any());
    }

    /** The session of the item is told once, also if the wake is its own. Without a deletion nobody else is told. */
    @Test
    void tellsTheSessionOfTheItemOnlyOfADeletionAndOnlyOnce() {
        answer("{\"ok\":true,\"value\":{\"position\":1}}");
        when(sessions.existsByWorkspaceIdAndAddress(eq(11L), any())).thenReturn(true);
        var own = SessionWoken.from(11, "shared:4", "inbox:1", Instant.EPOCH, 4L);
        removed(own);
        wakes.wake(own);
        verify(runtime).post(eq("event"), eq(11L), eq("session:shared:4"), eq("system"), any(), any());

        var question = SessionWoken.from(11, "shared:11/3/T1/C1", "inbox:2", Instant.EPOCH, 4L);
        doReturn(Optional.of(json.createObjectNode().put("effect", "TURN").put("item", "4")))
                .when(deliveries)
                .load(question);
        wakes.wake(question);
        verify(runtime).post(eq("event"), eq(11L), eq("session:shared:11/3/T1/C1"), eq("system"), any(), any());
        verify(runtime, times(2)).post(any(), anyLong(), any(), any(), any(), any());
    }

    private void answer(String answer) {
        when(runtime.post(any(), anyLong(), any(), any(), any(), any())).thenReturn(json.readTree(answer));
    }

    @Test
    void shouldRecordTheSessionBeforeItsFirstEventAndNameTheWakeByItsId() {
        answer("{\"ok\":true,\"value\":{\"position\":1}}");
        var woken = new SessionWoken(11, "personal:11/7");
        wakes.wake(woken);
        var body = ArgumentCaptor.forClass(JsonNode.class);
        var order = inOrder(sessions, runtime);
        order.verify(sessions).record(eq("personal:11/7"), eq(11L), eq(7L), any());
        order.verify(runtime)
                .post(
                        eq("event"),
                        eq(11L),
                        eq("session:personal:11/7"),
                        eq("system"),
                        eq(woken.id().toString()),
                        body.capture());
        assertThat(body.getValue().required("to").asString()).isEqualTo("personal:11/7");
        assertThat(body.getValue().at("/body/kind").asString()).isEqualTo("wake");
        assertThat(body.getValue().at("/cause/source").asString()).isEqualTo("event");

        wakes.wake(woken);
        verify(runtime, times(2))
                .post(
                        eq("event"),
                        eq(11L),
                        eq("session:personal:11/7"),
                        eq("system"),
                        eq(woken.id().toString()),
                        eq(body.getValue()));

        wakes.wake(new SessionWoken(11, "shared:5"));
        verify(sessions).record(eq("shared:5"), eq(11L), isNull(), any());
    }

    @Test
    void shouldMakeNoStoreForAnErasedPersonAFormerMemberOrAClosedWorkspace() {
        when(removals.holdForAccount(7, Removals.AccountWrite.CONTENT)).thenReturn(false, true);
        when(members.tryHold(11, 7)).thenReturn(WorkspaceLocks.Hold.INACTIVE, WorkspaceLocks.Hold.BUSY);
        when(workspaces.holdActive(11)).thenReturn(false);
        wakes.wake(new SessionWoken(11, "personal:11/7"));
        wakes.wake(new SessionWoken(11, "personal:11/7"));
        wakes.wake(new SessionWoken(11, "shared:5"));
        assertThatThrownBy(() -> wakes.wake(new SessionWoken(11, "personal:11/7")))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(runtime, sessions);
    }

    /** Nothing brings it again after the pause. Without an end, it would count as a question that waits for ever. */
    @Test
    void endsAQuestionThatComesWhileTheWorkspaceIsPaused() {
        var wake = objection();
        when(workspaces.holdActive(11)).thenReturn(false);
        wakes.wake(wake);
        verify(deliveries).decided(eq(11L), eq(4L), eq(wake.id()), any());
        verify(meters).ended(QuestionMeters.Outcome.STOPPED, null);
        removed(wake);
        wakes.wake(wake);
        verify(deliveries).decided(eq(11L), eq(4L), eq(wake.id()), any());
        verifyNoInteractions(runtime, sessions, reviews);
    }

    /** The runtime denies each call when the tokens of both sides differ. That says nothing about the question. */
    @Test
    void endsAQuestionOfAnErasedSessionButKeepsItWhileTheRuntimeDeniesTheCall() {
        var wake = objection();
        when(reviews.request(any(), any())).thenReturn(new AnotherLook.Answer.Refused("Not now."));
        answer("{\"ok\":false,\"reason\":\"denied\"}");
        assertThatThrownBy(() -> wakes.wake(wake)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(meters);
        answer("{\"ok\":false,\"reason\":\"gone\"}");
        wakes.wake(wake);
        verify(deliveries).decided(eq(11L), eq(4L), eq(wake.id()), any());
        verify(meters).ended(QuestionMeters.Outcome.WITHDRAWN, null);
    }

    @Test
    void shouldRefuseASessionOfAnotherWorkspace() {
        assertThatThrownBy(() -> wakes.wake(new SessionWoken(11, "personal:12/7")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(runtime, sessions);
    }

    @Test
    void shouldStopForAnErasedSessionAndRepeatForABusyRuntime() {
        answer("{\"ok\":false,\"reason\":\"gone\"}");
        assertThatCode(() -> wakes.wake(new SessionWoken(11, "shared:5"))).doesNotThrowAnyException();
        answer("{\"ok\":false,\"reason\":\"unknown\"}");
        assertThatThrownBy(() -> wakes.wake(new SessionWoken(11, "shared:5")))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldWaitWhileTheConversationsOfThePersonMove() {
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                .when(absorption)
                .check(11, 7);
        assertThatThrownBy(() -> wakes.wake(new SessionWoken(11, "personal:11/7")))
                .isInstanceOf(ResponseStatusException.class);
        verify(runtime, never()).post(any(), anyLong(), any(), any(), any(), any());
    }
}
