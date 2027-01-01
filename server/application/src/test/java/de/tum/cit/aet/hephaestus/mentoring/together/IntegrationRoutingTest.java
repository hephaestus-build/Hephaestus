package de.tum.cit.aet.hephaestus.mentoring.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.work.api.ObservedItems;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class IntegrationRoutingTest {
    @Test
    void directMessagesStayInTheirChannelAndNeedAnActiveMemberButNoWorkItem() {
        var items = mock(ObservedItems.class);
        var accounts = mock(AccountIdentityQuery.class);
        var members = mock(WorkspaceMemberships.class);
        var events = new ArrayList<Object>();
        var routing = new IntegrationRouting(
                mock(), items, accounts, members, mock(), mock(), mock(), mock(), events::add, mock());
        var principal = new Principal(1, 2, 3, "chat", "team", "bot");
        var fact = new Observation(
                Observation.Kind.MESSAGE_ADDED,
                null,
                "open",
                Optional.empty(),
                Optional.of("D1"),
                Optional.of("m"),
                Optional.empty(),
                Observation.Actor.PERSON,
                Optional.of("writer"),
                Optional.empty(),
                Observation.Address.DIRECT);
        var cause = new Observation.Cause(new Receiver(1, 2), Optional.empty(), "inbox:1", Instant.EPOCH);
        var source = new Observation.Observed(cause, Optional.of("1"), fact);
        when(accounts.resolveActiveAccountId(3L, "writer", "team")).thenReturn(Optional.of(4L));
        assertThat(EventRouter.decide(source, routing.facts(source, principal, Optional.empty())))
                .isEmpty();
        when(members.activeRole(1, 4)).thenReturn(Optional.of(WorkspaceRole.MEMBER));
        EventRouter.decide(source, routing.facts(source, principal, Optional.empty()))
                .forEach(route -> routing.apply(route, principal, Optional.empty()));
        assertThat(events)
                .containsExactly(
                        new Observation.DirectMessage(new Observation.DirectSession(1, 2, 4, "D1"), cause, "m", true));
        verifyNoInteractions(items);
    }
}
