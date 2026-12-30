package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.recorded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService.IndexedItem;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;

class RepositoryRemovalRecoveryAdapterTest extends BaseUnitTest {
    private static final String ORIGINAL = "https://first.example.org";
    private static final String PEER = "https://second.example.org";
    private final RepositoryMonitorCommands commands = mock();
    private final RepositoryMonitorSources monitors = mock();
    private final RepositoryRepository repositories = mock();
    private final ItemIndexService items = mock();
    private final UnusedRepositories unused = mock();
    private final ActiveGitLabStops stops = mock();
    private final RecordedConnections connections = mock();
    private final IdentityProviderLookup providers = mock();
    private final ApplicationEventPublisher events = mock();
    private final RepositoryRemovalRecoveryAdapter recovery = new RepositoryRemovalRecoveryAdapter(
            commands, monitors, repositories, items, unused, stops, connections, providers, events);

    private void differentServers() {
        when(connections.findAll(1L))
                .thenReturn(List.of(
                        recorded(gitLab(3L, 42L, PEER), ConnectionState.ACTIVE),
                        recorded(gitLab(2L, 42L, ORIGINAL), ConnectionState.DISCONNECTED)));
    }

    @Test
    void shouldNotStopTheActivePeerWhenAnOldFactDoesNotNameTheServer() {
        differentServers();
        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null)).isFalse();
        verifyNoInteractions(stops, commands, events, unused);
    }

    @Test
    void shouldRejectAConnectionFromAnotherOriginEvenWhenTheNativeIdMatches() {
        differentServers();
        var repository = new Repository();
        repository.setNativeId(5L);
        repository.setProviderId(6L);
        when(repositories.findById(4L)).thenReturn(Optional.of(repository));
        when(providers.findId(IdentityProviderType.GITLAB, PEER)).thenReturn(Optional.of(7L));

        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 3L)).isFalse();
        verifyNoInteractions(stops, commands, events, unused);
    }

    @Test
    void shouldRemoveOnlyTheRecordedImportEvenAfterDisconnect() {
        differentServers();
        when(stops.stopAgain(1L, 2L, 5L)).thenReturn(true);
        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 2L)).isTrue();
        verify(monitors).monitorIdOf(1L, 2L, 5L);
        verify(events).publishEvent(new RepositoryMonitoringChangedEvent(1L, 2L, List.of(4L)));
        verify(unused).deleteIfUnused(4L);
    }

    @ParameterizedTest
    @ValueSource(longs = {2, 3})
    void shouldReplayOnlyTheNamedImportTwiceWhenTwoGroupsShareTheServer(long owner) {
        sameServer();
        var root = new ItemRef(1L, 8L, ScmItemEvents.REPOSITORY, 4L, null, null, owner, "GITLAB");
        when(items.find(1L, 8L))
                .thenReturn(Optional.of(new IndexedItem(root, false, owner)))
                .thenReturn(Optional.of(new IndexedItem(root, true, owner)));
        when(stops.stopAgain(1L, owner, 5L)).thenReturn(true);

        for (int attempt = 0; attempt < 2; attempt++)
            assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null)).isTrue();

        verify(stops, times(2)).stopAgain(1L, owner, 5L);
        verify(monitors, times(2)).monitorIdOf(1L, owner, 5L);
        verify(events, times(2)).publishEvent(new RepositoryMonitoringChangedEvent(1L, owner, List.of(4L)));
        verifyNoMoreInteractions(stops, monitors, events);
    }

    @Test
    void shouldBlockRecoveryWhenTheNamedItemBelongsToAnotherRepository() {
        var root = new ItemRef(1L, 8L, ScmItemEvents.REPOSITORY, 9L, null, null, 2L, "GITLAB");
        when(items.find(1L, 8L)).thenReturn(Optional.of(new IndexedItem(root, false, 2L)));

        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null));
        verifyNoInteractions(stops, monitors, commands, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenTheFactAndItemNameDifferentGroups() {
        var root = new ItemRef(1L, 8L, ScmItemEvents.REPOSITORY, 4L, null, null, 2L, "GITLAB");
        when(items.find(1L, 8L)).thenReturn(Optional.of(new IndexedItem(root, false, 2L)));

        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 3L));
        verifyNoInteractions(stops, monitors, commands, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenAnAmbiguousProjectStillHasWork() {
        sameServer();
        when(repositories.isIndexedByWorkspace(1L, 4L)).thenReturn(true);

        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null));
        verifyNoInteractions(stops, monitors, commands, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenAMonitorCouldRestoreAccessToAnAmbiguousProject() {
        sameServer();
        when(monitors.monitorIdOf(1L, 3L, 5L)).thenReturn(Optional.of(10L));

        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null));
        verifyNoInteractions(stops, commands, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenTheProvenConnectionCannotStopTheProject() {
        differentServers();
        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 2L));
        verify(stops).stopAgain(1L, 2L, 5L);
        verifyNoInteractions(monitors, commands, events, unused);
    }

    private void sameServer() {
        var repository = new Repository();
        repository.setNativeId(5L);
        repository.setProviderId(6L);
        when(repositories.findById(4L)).thenReturn(Optional.of(repository));
        when(providers.findId(IdentityProviderType.GITLAB, ORIGINAL)).thenReturn(Optional.of(6L));
        when(connections.findAll(1L))
                .thenReturn(List.of(
                        recorded(gitLab(3L, 43L, ORIGINAL), ConnectionState.ACTIVE),
                        recorded(gitLab(2L, 42L, ORIGINAL), ConnectionState.DISCONNECTED)));
    }
}
