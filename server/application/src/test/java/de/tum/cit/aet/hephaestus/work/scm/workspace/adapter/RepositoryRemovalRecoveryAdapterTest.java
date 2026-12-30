package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.recorded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class RepositoryRemovalRecoveryAdapterTest extends BaseUnitTest {
    private static final String ORIGINAL = "https://first.example.org";
    private static final String PEER = "https://second.example.org";
    private final RepositoryMonitorCommands commands = mock();
    private final RepositoryMonitorSources monitors = mock();
    private final RepositoryRepository repositories = mock();
    private final UnusedRepositories unused = mock();
    private final ActiveGitLabStops stops = mock();
    private final RecordedConnections connections = mock();
    private final IdentityProviderLookup providers = mock();
    private final ApplicationEventPublisher events = mock();
    private final RepositoryRemovalRecoveryAdapter recovery = new RepositoryRemovalRecoveryAdapter(
            commands, monitors, repositories, unused, stops, connections, providers, events);

    @BeforeEach
    void sources() {
        when(connections.findAll(1L))
                .thenReturn(List.of(
                        recorded(gitLab(3L, 42L, PEER), ConnectionState.ACTIVE),
                        recorded(gitLab(2L, 42L, ORIGINAL), ConnectionState.DISCONNECTED)));
    }

    @Test
    void shouldNotStopTheActivePeerWhenAnOldFactDoesNotNameTheServer() {
        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 5L, null, UUID.randomUUID()))
                .isFalse();
        verifyNoInteractions(stops, monitors, commands, events, unused);
    }

    @Test
    void shouldRejectAConnectionFromAnotherOriginEvenWhenTheNativeIdMatches() {
        var repository = new Repository();
        repository.setNativeId(5L);
        repository.setProviderId(6L);
        when(repositories.findById(4L)).thenReturn(Optional.of(repository));
        when(providers.findId(IdentityProviderType.GITLAB, PEER)).thenReturn(Optional.of(7L));

        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 5L, 3L, UUID.randomUUID()))
                .isFalse();
        verifyNoInteractions(stops, monitors, commands, events, unused);
    }

    @Test
    void shouldRemoveOnlyTheRecordedImportEvenAfterDisconnect() {
        when(stops.stopAgain(1L, 2L, 5L)).thenReturn(true);
        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 5L, 2L, UUID.randomUUID()))
                .isTrue();
        verify(monitors).monitorIdOf(1L, 2L, 5L);
        verify(events).publishEvent(new RepositoryMonitoringChangedEvent(1L, 2L, List.of(4L)));
        verify(unused).deleteIfUnused(4L);
    }
}
