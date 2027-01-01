package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client.FigmaOAuth;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaGrantRepository.Binding;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaMemberAccess.Grant;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaMemberAccess.Member;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaMemberAccess.Revision;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("unit")
class FigmaMemberAccessTest {
    @Test
    void aReconnectDuringTheLiveCheckDiscardsTheAnswer() {
        AccountIdentityQuery identities = mock();
        ConnectionLocks locks = mock();
        FigmaOAuth oauth = mock();
        FigmaGrantRepository rows = mock();
        var access = new FigmaMemberAccess(
                identities,
                locks,
                mock(),
                oauth,
                rows,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.systemUTC(),
                mock(),
                mock());
        var app = UUID.randomUUID();
        var member = new Member(1, 2, 3, 4, "reader", 5, app);
        var grant = new Grant(new Revision(UUID.randomUUID(), 1), new OAuthToken(app, "read", "renew", Instant.MAX));
        when(rows.binding(1, 2))
                .thenReturn(Optional.of(new Binding(3, 5, app)))
                .thenReturn(Optional.of(new Binding(3, 6, app)));
        when(identities.activeLinksForAccount(7L)).thenReturn(List.of(new IdentityView(4L, 3L, "reader", "")));
        when(rows.grant(member)).thenReturn(Optional.of(grant));
        when(oauth.canRead(grant.token(), "abc")).thenReturn(true);
        when(identities.holdActiveLinks(3L, Set.of("reader"), "")).thenReturn(Map.of("reader", 4L));
        when(locks.shareActive(1, 2)).thenReturn(true);

        assertThat(access.stillAllowed(new Receiver(1, 2), 7, "abc")).isFalse();
        verify(oauth).canRead(grant.token(), "abc");
        verify(locks).shareActive(1, 2);
        verify(rows, never()).confirm(member, grant.revision(), "abc", true, false);
    }
}
