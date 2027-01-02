package de.tum.cit.aet.hephaestus.context.integrations.slack.access.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DirectMessagePermission.Recipient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.domain.SlackDirectMessageGrants;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SlackDirectMessageGrantAdapterTest extends BaseUnitTest {
    @Test
    void checksTheCurrentSenderMembershipAndLinkEvenIfTheRowStillExists() {
        var grants = mock(SlackDirectMessageGrants.class);
        var identities = mock(AccountIdentityQuery.class);
        var teams = mock(MessageTeams.class);
        var members = mock(AccountMembershipQuery.class);
        var providers = mock(GitProviderRegistry.class);
        var permission = new SlackDirectMessageGrantAdapter(
                grants, identities, teams, members, mock(EndedConnections.class), providers, mock(ActorPlaces.class));
        var owner = new Principal(9, 3, 5, "slack", "T1", "UHEPH");
        var token = new ConnectionFencingToken(3, IntegrationKind.SLACK, 1, 1);
        when(teams.findUse(9, 3))
                .thenReturn(new MessageUse(new MessageTeam(9, "T1", "UHEPH", token, Instant.EPOCH), false));
        when(members.isActiveMember(9, 7)).thenReturn(true);
        when(identities.resolveActiveAccountId(5L, "ULEE", "T1")).thenReturn(Optional.of(7L));
        assertThat(permission.allows(owner, 7, "ULEE")).isFalse();
        assertThat(permission.recipient(9, 7)).isEmpty();
        when(providers.findServerId("SLACK", "https://slack.com")).thenReturn(Optional.of(5L));
        when(grants.find(9, 7))
                .thenReturn(Optional.of(new SlackDirectMessageGrants.Grant(9, 3, "ULEE", Instant.EPOCH)));
        assertThat(permission.recipient(9, 7)).isEmpty();
        when(grants.hold(9, 7, 3, "ULEE")).thenReturn(true);
        assertThat(permission.allows(owner, 7, "ULEE")).isTrue();
        assertThat(permission.recipient(9, 7)).contains(new Recipient(owner, "ULEE"));
        assertThat(permission.allows(new Principal(9, 3, 5, "slack", "T1", "UOLD"), 7, "ULEE"))
                .isFalse();
        when(members.isActiveMember(9, 7)).thenReturn(false);
        assertThat(permission.recipient(9, 7)).isEmpty();
        assertThat(permission.allows(owner, 7, "ULEE")).isFalse();
        when(members.isActiveMember(9, 7)).thenReturn(true);
        when(identities.resolveActiveAccountId(5L, "ULEE", "T1")).thenReturn(Optional.of(8L));
        assertThat(permission.allows(owner, 7, "ULEE")).isFalse();
        assertThat(permission.recipient(9, 7)).isEmpty();
    }
}
