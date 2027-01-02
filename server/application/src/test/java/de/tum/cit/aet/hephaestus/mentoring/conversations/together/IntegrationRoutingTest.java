package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DeliveryId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.Conversations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.SwitchLevel;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalMessageIntake;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
import de.tum.cit.aet.hephaestus.reviews.triggers.ReviewTriggers;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class IntegrationRoutingTest {
    private final MentoringPermission permission = MentoringSwitchFixtures.allOn();

    @Test
    void directMessagesStayInTheirChannelAndNeedAnActiveMemberButNoWorkItem() {
        var items = mock(ObservedItems.class);
        var accounts = mock(AccountIdentityQuery.class);
        var members = mock(WorkspaceMemberships.class);
        var events = mock(ApplicationEventPublisher.class);
        var intake = mock(PersonalMessageIntake.class);
        var routing = new IntegrationRouting(
                items,
                accounts,
                members,
                mock(),
                mock(),
                mock(),
                mock(),
                events,
                mock(),
                permission,
                Optional.of(intake));
        var principal = new Principal(1, 2, 3, "chat", "team", "bot");
        var fact = new Observation(
                EventType.COMMENT_ADDED,
                null,
                "open",
                Optional.empty(),
                Optional.of("D1"),
                Optional.of(new MessageId("m")),
                Optional.empty(),
                Observation.Actor.PERSON,
                Optional.of("writer"),
                Optional.empty(),
                Observation.Address.DIRECT);
        var cause = new Observation.Cause(new Receiver(1, 2), Optional.empty(), "inbox:1", Instant.EPOCH);
        var source = new Observation.Observed(cause, Optional.of(new DeliveryId("1")), fact);
        when(accounts.resolveActiveAccountId(3L, "writer", "team")).thenReturn(Optional.of(4L));
        assertThat(EventRouter.decide(source, routing.facts(source, principal, Optional.empty())))
                .isEmpty();
        when(members.activeRole(1, 4)).thenReturn(Optional.of(WorkspaceRole.MEMBER));
        var input = new Observation.DirectInput("Please explain the decision", false);
        EventRouter.decide(source, routing.facts(source, principal, Optional.empty()))
                .forEach(route -> routing.direct(
                        new Observation.DirectMessage(route.account().orElseThrow(), source, principal.team(), input)));
        verify(intake).receive(new Observation.DirectMessage(4, source, principal.team(), input));
        verifyNoInteractions(items, events);
    }

    @Test
    void acknowledgesTheExactMessageOnlyWhileThisSessionIsAnswering() {
        var items = mock(ObservedItems.class);
        var actions = mock(IntegrationActions.class);
        var plans = mock(PlanLock.class);
        var routing = new IntegrationRouting(
                items, mock(), mock(), actions, mock(), mock(), plans, mock(), mock(), permission, Optional.empty());
        var principal = new Principal(1, 2, 3, "notes", "team", "bot");
        var fact = new Observation(
                EventType.COMMENT_ADDED,
                "4",
                "open",
                Optional.of(new ProviderVersion("head")),
                Optional.of("thread"),
                Optional.of(new MessageId("msg")),
                Optional.empty(),
                Observation.Actor.PERSON,
                Optional.of("writer"),
                Optional.empty(),
                Observation.Address.MENTION);
        var cause = new Observation.Cause(new Receiver(1, 2), Optional.empty(), "inbox:1", Instant.EPOCH);
        var observed = new Observation.Observed(cause, Optional.of(new DeliveryId("1")), fact);
        var current = Optional.of(new Integration.State(new ProviderVersion("head"), "readers", "msg", "open"));
        when(items.hold(principal, 4)).thenReturn(Optional.of(mock(ItemKind.class)));
        when(items.place(1, 4)).thenReturn("1/3/team/C1");
        var step = mock(PlanLock.Step.class);
        when(plans.lock(1, 4)).thenReturn(step);
        when(step.arrived(cause.id())).thenReturn(null, 1L);
        assertThat(EventRouter.decide(observed, routing.facts(observed, principal, current)))
                .noneMatch(EventRouter.Route::acknowledge);
        when(actions.reaction(principal)).thenReturn(Optional.of("react"));
        var routes = EventRouter.decide(observed, routing.facts(observed, principal, current));
        for (int repeat = 0; repeat < 2; repeat++) routes.forEach(route -> routing.apply(route, principal, current));
        var source = ArgumentCaptor.forClass(IntegrationActions.Source.class);
        var input = ArgumentCaptor.forClass(ActionInput.React.class);
        verify(actions).acknowledge(source.capture(), input.capture(), isNull(), isNull(), any());
        var wake = SessionWoken.from(1, Sessions.place("1/3/team/C1"), cause.id(), cause.at(), 4L);
        assertThat(source.getValue().decision()).isEqualTo(wake.id().toString());
        verify(step).observed(eq(wake), any(), any(), any(), any());
        assertThat(input.getValue().message().object()).isEqualTo("msg");
        var deliveries = mock(SessionDeliveries.class);
        var authority = new QuestionActions(deliveries, items);
        when(items.holdForAction(principal, 4)).thenReturn(true);
        assertThat(authority.hold(source.getValue())).isFalse();
        when(deliveries.answering(1, 4, 2, wake.id(), cause.id())).thenReturn(true);
        assertThat(authority.hold(source.getValue())).isTrue();
    }

    @Test
    void answersNoQuestionOnWorkWhileARestoreHoldsWritesOrTheWorkspaceIsOff() {
        var items = mock(ObservedItems.class);
        var plans = mock(PlanLock.class);
        var restore = mock(RestoreHold.class);
        var routing = new IntegrationRouting(
                items, mock(), mock(), mock(), mock(), mock(), plans, mock(), restore, permission, Optional.empty());
        var principal = new Principal(1, 2, 3, "notes", "team", "bot");
        var fact = new Observation(
                EventType.COMMENT_ADDED,
                "4",
                "open",
                Optional.of(new ProviderVersion("head")),
                Optional.of("thread"),
                Optional.of(new MessageId("msg")),
                Optional.empty(),
                Observation.Actor.PERSON,
                Optional.of("writer"),
                Optional.empty(),
                Observation.Address.MENTION);
        var cause = new Observation.Cause(new Receiver(1, 2), Optional.empty(), "inbox:1", Instant.EPOCH);
        var question = new Observation.Observed(cause, Optional.of(new DeliveryId("1")), fact);
        var current = Optional.of(new Integration.State(new ProviderVersion("head"), "readers", "msg", "open"));
        when(items.hold(principal, 4)).thenReturn(Optional.of(mock(ItemKind.class)));
        assertThat(EventRouter.decide(question, routing.facts(question, principal, current)))
                .extracting(EventRouter.Route::effect)
                .contains(EventRouter.Effect.TURN);

        when(restore.isUp()).thenReturn(true);
        var held = routing.facts(question, principal, current);
        assertThat(EventRouter.decide(question, held))
                .extracting(EventRouter.Route::effect)
                .containsOnly(EventRouter.Effect.NOTE);
        assertThat(EventRouter.unanswered(question, held, false)).contains(Unanswered.RESTORE_HOLD);

        when(restore.isUp()).thenReturn(false);
        when(permission.off(1, 2L, Conversations.SHARED)).thenReturn(Optional.of(SwitchLevel.WORKSPACE));
        var off = routing.facts(question, principal, current);
        assertThat(EventRouter.decide(question, off))
                .extracting(EventRouter.Route::effect)
                .containsOnly(EventRouter.Effect.NOTE);
        assertThat(EventRouter.unanswered(question, off, false)).contains(Unanswered.OFF_FOR_WORKSPACE);
    }

    @Test
    void recordsANewVersionOnlyOfAnItemThatTheConnectionSupplies() {
        var items = mock(ObservedItems.class);
        var reviews = mock(ReviewTriggers.class);
        var routing = new IntegrationRouting(
                items, mock(), mock(), mock(), reviews, mock(), mock(), mock(), mock(), permission, Optional.empty());
        var principal = new Principal(1, 2, 3, "notes", "team", "bot");
        var fact = new Observation(
                EventType.NEW_VERSION,
                "4",
                "open",
                Optional.of(new ProviderVersion("head")),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Observation.Actor.BOT,
                Optional.of("writer"),
                Optional.empty(),
                Observation.Address.SHARED);
        var cause = new Observation.Cause(new Receiver(1, 2), Optional.empty(), "inbox:1", Instant.EPOCH);
        var observed = new Observation.Observed(cause, Optional.of(new DeliveryId("1")), fact);
        when(items.hold(principal, 4)).thenReturn(Optional.empty());
        routing.record(observed, principal);
        verifyNoInteractions(reviews);
        var kind = new ItemKind("outline.document");
        when(items.hold(principal, 4)).thenReturn(Optional.of(kind));
        routing.record(observed, principal);
        verify(reviews).record(observed, 4, kind);
    }

    /** The plan keeps who wrote to Hephaestus, so the session can write to them as they want. */
    @Test
    void namesTheLinkedMemberWhoWroteToHephaestus() {
        var items = mock(ObservedItems.class);
        var accounts = mock(AccountIdentityQuery.class);
        var members = mock(WorkspaceMemberships.class);
        var plans = mock(PlanLock.class);
        var routing = new IntegrationRouting(
                items, accounts, members, mock(), mock(), mock(), plans, mock(), mock(), permission, Optional.empty());
        var principal = new Principal(1, 2, 3, "notes", "team", "bot");
        var current = Optional.of(new Integration.State(new ProviderVersion("head"), "readers", "msg", "open"));
        when(items.hold(principal, 4)).thenReturn(Optional.of(mock(ItemKind.class)));
        var step = mock(PlanLock.Step.class);
        when(plans.lock(1, 4)).thenReturn(step);
        when(step.arrived(any())).thenReturn(null);
        when(members.activeRole(1, 7)).thenReturn(Optional.of(WorkspaceRole.MEMBER));
        when(accounts.resolveActiveAccountId(3L, "linked", "team")).thenReturn(Optional.of(7L));
        when(accounts.resolveActiveAccountId(3L, "left", "team")).thenReturn(Optional.of(8L));

        assertThat(touches(routing, step, principal, current, "linked", Observation.Address.MENTION))
                .containsExactly("thread:thread", "person:7");
        for (var other : List.of("left", "unknown"))
            assertThat(touches(routing, step, principal, current, other, Observation.Address.MENTION))
                    .containsExactly("thread:thread");
        assertThat(touches(routing, step, principal, current, "linked", Observation.Address.SHARED))
                .as("they wrote to somebody else")
                .containsExactly("thread:thread");
    }

    private static List<String> touches(
            IntegrationRouting routing,
            PlanLock.Step step,
            Principal principal,
            Optional<Integration.State> current,
            String writer,
            Observation.Address address) {
        clearInvocations(step);
        var fact = new Observation(
                EventType.COMMENT_ADDED,
                "4",
                "open",
                Optional.of(new ProviderVersion("head")),
                Optional.of("thread"),
                Optional.of(new MessageId("msg")),
                Optional.empty(),
                Observation.Actor.PERSON,
                Optional.of(writer),
                Optional.empty(),
                address);
        var cause = new Observation.Cause(new Receiver(1, 2), Optional.empty(), "inbox:1", Instant.EPOCH);
        var observed = new Observation.Observed(cause, Optional.of(new DeliveryId("1")), fact);
        EventRouter.decide(observed, routing.facts(observed, principal, current)).stream()
                .filter(route -> route.to() == EventRouter.Destination.SHARED)
                .forEach(route -> routing.apply(route, principal, current));
        ArgumentCaptor<List<String>> touches = ArgumentCaptor.captor();
        verify(step).observed(any(), any(), any(), touches.capture(), any());
        return touches.getValue();
    }
}
