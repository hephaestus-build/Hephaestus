package de.tum.cit.aet.hephaestus.connections.connection;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.TestTool;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources.Access;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources.Missing;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RepositorySourceQueryTest extends BaseUnitTest {
    private static final String SERVER = "https://gitlab.example.test";
    private static final IdentityProviderLookup.Provider PROVIDER =
            new IdentityProviderLookup.Provider(7L, IdentityProviderType.GITLAB, SERVER);

    private final ActiveConnections sources = mock(ActiveConnections.class);
    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final RepositorySourceQuery query =
            new RepositorySourceQuery(sources, providers, connections, TestTool.catalog());

    @Test
    void shouldResolveOnlyTheExactToolPath() {
        when(sources.findActive(1L, IntegrationKind.GITLAB)).thenReturn(Optional.of(gitLab(10L, 41L, SERVER)));
        when(providers.findId(IdentityProviderType.GITLAB, SERVER)).thenReturn(Optional.of(7L));

        assertThat(query.providerId(1L, "gitlab")).contains(7L);
        assertThat(query.providerId(1L, "GITLAB")).isEmpty();
        assertThat(query.providerId(1L, "unknown")).isEmpty();
    }

    @Test
    void shouldCaptureOnlyTheNamedConnectionWhenTwoGroupsShareAServer() {
        var first = new Access(10L, 1L, 2L, 3L, null, false, false, Instant.EPOCH);
        var second = new Access(11L, 4L, 5L, 6L, null, true, true, Instant.EPOCH);
        when(providers.findById(7L)).thenReturn(Optional.of(PROVIDER));
        when(connections.repositoryAccess(1L, "GITLAB", SERVER)).thenReturn(List.of(first, second));
        when(connections.repositoryAccess(1L, "GITLAB", SERVER, 11L)).thenReturn(Optional.of(second));

        assertThat(query.capture(1L, 7L)).isEqualTo(Missing.NO_ACTIVE_SOURCE);
        assertThat(query.capture(1L, 7L, 11L)).isEqualTo(second);
        assertThat(query.capture(1L, 7L, 12L)).isEqualTo(Missing.NO_ACTIVE_SOURCE);
        assertThat(query.capture(2L, 7L, 11L)).isEqualTo(Missing.NO_ACTIVE_SOURCE);
        assertThat(query.capture(1L, 8L, 11L)).isEqualTo(Missing.UNREGISTERED_PROVIDER);
    }

    @Test
    void shouldKeepDistinctProviderRegistrationsAtTheSameOrigin() {
        var alias = new IdentityProviderLookup.Provider(8L, IdentityProviderType.GITLAB, SERVER + "/");
        when(sources.activeSources(1L))
                .thenReturn(List.of(
                        gitLab(10L, 41L, SERVER), gitLab(11L, 42L, SERVER), gitLab(12L, 43L, alias.serverUrl())));
        when(providers.atOrigins(IdentityProviderType.GITLAB, Set.of(SERVER))).thenReturn(List.of(alias, PROVIDER));

        assertThat(query.providerIds(1L)).isEqualTo(Map.of(10L, 7L, 11L, 7L, 12L, 8L));
    }
}
