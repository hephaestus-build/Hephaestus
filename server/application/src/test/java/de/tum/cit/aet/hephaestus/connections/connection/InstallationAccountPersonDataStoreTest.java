package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ProviderLogin;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ProviderPersonLookup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceNamespaceErasure;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class InstallationAccountPersonDataStoreTest extends BaseUnitTest {

    private static final String GITHUB = "https://github.com";

    @Test
    void shouldSelectOnlyTheConnectionsAtTheProviderOfTheLoginInTheTextOrderOfTheirIds() {
        var people = mock(ProviderPersonLookup.class);
        var providers = mock(IdentityProviderLookup.class);
        var workspaces = mock(WorkspaceNamespaceErasure.class);
        var sources = mock(RecordedConnections.class);
        var person = new PersonScope(1L, List.of(), List.of(5L));
        when(people.logins(person.userIds())).thenReturn(List.of(new ProviderLogin(7L, 583L, "octocat")));
        when(providers.findById(7L))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(7L, IdentityProviderType.GITHUB, GITHUB)));
        when(workspaces.findPersonal("octocat")).thenReturn(List.of(3L, 20L));
        when(sources.findAll(3))
                .thenReturn(List.of(
                        active(ActiveConnectionFixtures.gitHubToken(9, GITHUB)),
                        active(ActiveConnectionFixtures.gitHubToken(11, GITHUB)),
                        // The same login at another provider or at another server can be another person.
                        active(ActiveConnectionFixtures.gitLab(12, 41, GITHUB)),
                        active(ActiveConnectionFixtures.gitHubToken(13, "https://github.example.org"))));
        when(sources.findAll(20)).thenReturn(List.of(active(ActiveConnectionFixtures.gitHubToken(10, GITHUB))));
        var store = new InstallationAccountPersonDataStore(
                JsonMapper.builder().build(),
                List.of(people),
                providers,
                workspaces,
                sources,
                mock(ConnectionQueries.class),
                mock(ConnectionRepository.class),
                mock(ErasedNamespaces.class));

        var selection = store.select(person);

        assertThat(selection.rows()).containsExactly(row("10", "20"), row("11", "3"), row("9", "3"));
    }

    private static RecordedConnection active(ActiveConnection connection) {
        return ActiveConnectionFixtures.recorded(connection, ConnectionState.ACTIVE);
    }

    private static RowKey row(String id, String workspaceId) {
        return new RowKey(Map.of("id", id, "workspace_id", workspaceId));
    }
}
