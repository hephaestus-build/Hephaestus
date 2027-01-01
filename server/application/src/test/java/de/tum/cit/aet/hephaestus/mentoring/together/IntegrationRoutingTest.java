package de.tum.cit.aet.hephaestus.mentoring.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.actions.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.connections.integrations.DeliveryId;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.mentoring.runtime.PersonalMessageIntake;
import de.tum.cit.aet.hephaestus.work.api.ObservedItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class IntegrationRoutingTest {
    @Test
    void directMessagesStayInTheirChannelAndNeedAnActiveMemberButNoWorkItem() {
        var items = mock(ObservedItems.class);
        var accounts = mock(AccountIdentityQuery.class);
        var members = mock(WorkspaceMemberships.class);
        var events = mock(ApplicationEventPublisher.class);
        var intake = mock(PersonalMessageIntake.class);
        var routing = new IntegrationRouting(
                items, accounts, members, mock(), mock(), mock(), mock(), events, mock(), Optional.of(intake));
        var principal = new Principal(1, 2, 3, "chat", "team", "bot");
        var fact = new Observation(
                Observation.Kind.MESSAGE_ADDED,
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
                items, mock(), mock(), actions, mock(), mock(), plans, mock(), mock(), Optional.empty());
        var principal = new Principal(1, 2, 3, "notes", "team", "bot");
        var fact = new Observation(
                Observation.Kind.MESSAGE_ADDED,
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
        var wake = SessionWoken.from(1, Sessions.shared(4), cause.id(), cause.at(), true);
        assertThat(source.getValue().decision()).isEqualTo(wake.id().toString());
        assertThat(input.getValue().message().object()).isEqualTo("msg");
        var deliveries = mock(SessionDeliveries.class);
        var authority = new QuestionActions(deliveries, items);
        when(items.holdForAction(principal, 4)).thenReturn(true);
        assertThat(authority.hold(source.getValue())).isFalse();
        when(deliveries.answering(1, 4, 2, wake.id(), cause.id())).thenReturn(true);
        assertThat(authority.hold(source.getValue())).isTrue();
    }
}
