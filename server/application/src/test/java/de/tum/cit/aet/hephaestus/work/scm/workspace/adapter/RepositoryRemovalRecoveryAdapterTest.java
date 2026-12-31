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
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService.Source;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;

class RepositoryRemovalRecoveryAdapterTest extends BaseUnitTest {
    private static final String ORIGINAL = "https://first.example.org";
    private static final String PEER = "https://second.example.org";
    private final RepositoryMonitors monitors = mock();
    private final StoredWorkReader work = mock();
    private final ItemIndexService items = mock();
    private final UnusedRepositories unused = mock();
    private final ActiveGitLabStops stops = mock();
    private final RecordedConnections connections = mock();
    private final IdentityProviderLookup providers = mock();
    private final ApplicationEventPublisher events = mock();
    private final RepositoryRemovalRecoveryAdapter recovery =
            new RepositoryRemovalRecoveryAdapter(monitors, work, items, unused, stops, connections, providers, events);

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
        verifyNoInteractions(stops, events, unused);
    }

    @Test
    void shouldRejectAConnectionFromAnotherOriginEvenWhenTheNativeIdMatches() {
        differentServers();
        when(work.repository(4L)).thenReturn(Optional.of(new StoredRepository(4L, 6L, 5L, "group/project", null)));
        when(providers.findId(IdentityProviderType.GITLAB, PEER)).thenReturn(Optional.of(7L));

        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 3L)).isFalse();
        verifyNoInteractions(stops, events, unused);
    }

    @Test
    void shouldRemoveOnlyTheRecordedImportEvenAfterDisconnect() {
        differentServers();
        when(stops.stopAgain(1L, 2L, 5L)).thenReturn(true);
        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 2L)).isTrue();
        verify(monitors).find(1L, 2L, 5L);
        verify(events).publishEvent(new RepositoryMonitoringChangedEvent(1L, 2L, List.of(4L)));
        verify(unused).deleteIfUnused(4L);
    }

    @ParameterizedTest
    @ValueSource(longs = {2, 3})
    void shouldReplayOnlyTheNamedImportTwiceWhenTwoGroupsShareTheServer(long owner) {
        sameServer();
        var root = new ItemRef(1L, 8L, ScmItemEvents.REPOSITORY, 4L, null, owner, "GITLAB");
        when(items.find(1L, 8L))
                .thenReturn(Optional.of(new IndexedItem(root, false, owner)))
                .thenReturn(Optional.of(new IndexedItem(root, true, owner)));
        reads(owner, root);
        when(stops.stopAgain(1L, owner, 5L)).thenReturn(true);

        for (int attempt = 0; attempt < 2; attempt++)
            assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null)).isTrue();

        verify(stops, times(2)).stopAgain(1L, owner, 5L);
        verify(monitors, times(2)).find(1L, owner, 5L);
        verify(events, times(2)).publishEvent(new RepositoryMonitoringChangedEvent(1L, owner, List.of(4L)));
        verifyNoMoreInteractions(stops, monitors, events);
    }

    /** The peer reads the project alone after the first replay. The second one must not stop it for the peer. */
    @Test
    void shouldReplayOnlyOnTheRecordedGroupWhenBothGroupsReadTheItem() {
        sameServer();
        var before = new ItemRef(1L, 8L, ScmItemEvents.REPOSITORY, 4L, null, 2L, "GITLAB");
        var after = new ItemRef(1L, 8L, ScmItemEvents.REPOSITORY, 4L, null, 3L, "GITLAB");
        when(items.find(1L, 8L))
                .thenReturn(Optional.of(new IndexedItem(before, false, 2L)))
                .thenReturn(Optional.of(new IndexedItem(after, false, 3L)));
        reads(2L, before);
        reads(3L, before);
        when(stops.stopAgain(1L, 2L, 5L)).thenReturn(true);

        for (int attempt = 0; attempt < 2; attempt++)
            assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 2L)).isTrue();

        verify(stops, times(2)).stopAgain(1L, 2L, 5L);
        verify(events, times(2)).publishEvent(new RepositoryMonitoringChangedEvent(1L, 2L, List.of(4L)));
        verifyNoMoreInteractions(stops, events);
    }

    @Test
    void shouldBlockRecoveryWhenAnOldFactNamesNoneOfTheGroupsThatReadTheItem() {
        sameServer();
        var root = new ItemRef(1L, 8L, ScmItemEvents.REPOSITORY, 4L, null, 3L, "GITLAB");
        when(items.find(1L, 8L)).thenReturn(Optional.of(new IndexedItem(root, false, 3L)));
        reads(2L, root);
        reads(3L, root);
        stillIndexed();

        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null));
        verifyNoInteractions(stops, events, unused);
    }

    private void reads(long connectionId, ItemRef item) {
        when(items.findOnConnection(1L, connectionId, ScmItemEvents.REPOSITORY.value(), 4L))
                .thenReturn(Optional.of(item));
    }

    @Test
    void shouldBlockRecoveryWhenTheNamedItemBelongsToAnotherRepository() {
        var root = new ItemRef(1L, 8L, ScmItemEvents.REPOSITORY, 9L, null, 2L, "GITLAB");
        when(items.find(1L, 8L)).thenReturn(Optional.of(new IndexedItem(root, false, 2L)));

        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null));
        verifyNoInteractions(stops, monitors, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenTheFactAndItemNameDifferentGroups() {
        var root = new ItemRef(1L, 8L, ScmItemEvents.REPOSITORY, 4L, null, 2L, "GITLAB");
        when(items.find(1L, 8L)).thenReturn(Optional.of(new IndexedItem(root, false, 2L)));

        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 3L));
        verifyNoInteractions(stops, monitors, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenAnAmbiguousProjectStillHasWork() {
        sameServer();
        stillIndexed();

        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null));
        verifyNoInteractions(stops, monitors, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenAMonitorCouldRestoreAccessToAnAmbiguousProject() {
        sameServer();
        when(monitors.find(1L, 3L, 5L))
                .thenReturn(Optional.of(new RepositoryMonitor(
                        10L, 1L, 3L, 5L, "group/project", List.of(), null, null, null, false, false)));

        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null));
        verifyNoInteractions(stops, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenTheProvenConnectionCannotStopTheProject() {
        differentServers();
        assertThatIllegalStateException().isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 2L));
        verify(stops).stopAgain(1L, 2L, 5L);
        verifyNoInteractions(monitors, events, unused);
    }

    private void stillIndexed() {
        var source = new Source(ScmItemEvents.REPOSITORY.value(), 4L);
        var root = new ItemRef(1L, 8L, ScmItemEvents.REPOSITORY, 4L, null, null, "GITLAB");
        when(items.idsOfSources(1L, List.of(source))).thenReturn(Map.of(8L, source));
        when(items.findAllIndexed(1L, Set.of(8L))).thenReturn(Map.of(8L, new IndexedItem(root, false, null)));
    }

    private void sameServer() {
        when(work.repository(4L)).thenReturn(Optional.of(new StoredRepository(4L, 6L, 5L, "group/project", null)));
        when(providers.findId(IdentityProviderType.GITLAB, ORIGINAL)).thenReturn(Optional.of(6L));
        when(connections.findAll(1L))
                .thenReturn(List.of(
                        recorded(gitLab(3L, 43L, ORIGINAL), ConnectionState.ACTIVE),
                        recorded(gitLab(2L, 42L, ORIGINAL), ConnectionState.DISCONNECTED)));
    }
}
