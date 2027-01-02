package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.adapter;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.recorded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService.IndexedItem;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ProjectStops;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RemovedRepositoryWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
    private final ScmItemQueryRepository selections = mock();
    private final UnusedRepositories unused = mock();
    private final ProjectStops stops = mock();
    private final RecordedConnections connections = mock();
    private final IdentityProviderLookup providers = mock();
    private final RemovedRepositoryWork derived = mock();
    private final ApplicationEventPublisher events = mock();
    private final RepositoryRemovalRecoveryAdapter recovery = new RepositoryRemovalRecoveryAdapter(
            monitors, work, items, selections, unused, stops, connections, providers, derived, events);

    private void differentServers() {
        when(stops.kind()).thenReturn(IntegrationKind.GITLAB);
        when(connections.findAll(1L))
                .thenReturn(List.of(
                        recorded(gitLab(3L, 42L, PEER), ConnectionState.ACTIVE),
                        recorded(gitLab(2L, 42L, ORIGINAL), ConnectionState.DISCONNECTED)));
    }

    @Test
    void shouldNotStopTheActivePeerWhenAnOldFactDoesNotNameTheServer() {
        differentServers();
        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null, null))
                .isFalse();
        verify(stops, never()).stopAgain(anyLong(), anyLong(), anyLong());
        verifyNoInteractions(events, unused);
    }

    @Test
    void shouldRejectAConnectionFromAnotherOriginEvenWhenTheNativeIdMatches() {
        differentServers();
        when(work.repository(4L))
                .thenReturn(Optional.of(new StoredRepository(4L, 6L, 5L, "group/project", null, null)));
        when(providers.findId(IdentityProviderType.GITLAB, PEER)).thenReturn(Optional.of(7L));

        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 3L, null)).isFalse();
        verify(stops, never()).stopAgain(anyLong(), anyLong(), anyLong());
        verifyNoInteractions(events, unused);
    }

    @Test
    void shouldRemoveOnlyTheRecordedImportEvenAfterDisconnect() {
        differentServers();
        when(stops.stopAgain(1L, 2L, 5L)).thenReturn(true);
        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 2L, null)).isTrue();
        verify(monitors).find(1L, 2L, 5L);
        verify(events).publishEvent(new RepositoryMonitoringChangedEvent(1L, 2L, List.of(4L)));
        verify(unused).deleteIfUnused(4L);
    }

    @Test
    void shouldEraseWhatRestedOnTheWorkBeforeTheWorkLosesItsConnection() {
        differentServers();
        when(stops.stopAgain(1L, 2L, 5L)).thenReturn(true);
        var through = Instant.parse("2026-01-03T00:05:00Z");

        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 2L, through))
                .isTrue();

        var order = inOrder(derived, events);
        order.verify(derived).eraseAgain(1L, 2L, List.of(4L), through);
        order.verify(events).publishEvent(new RepositoryMonitoringChangedEvent(1L, 2L, List.of(4L)));
    }

    /** A removal before this erasure existed has no such time. */
    @Test
    void shouldKeepWhatRestedOnTheWorkWhenTheRemovalKeptIt() {
        differentServers();
        when(stops.stopAgain(1L, 2L, 5L)).thenReturn(true);

        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 2L, null)).isTrue();

        verifyNoInteractions(derived);
    }

    @ParameterizedTest
    @ValueSource(longs = {2, 3})
    void shouldReplayOnlyTheNamedImportTwiceWhenTwoGroupsShareTheServer(long owner) {
        sameServer();
        var root = new ItemRef(1L, 8L, new ItemKind(ItemKind.GITLAB_PROJECT), owner);
        when(stops.projectKind()).thenReturn(new ItemKind(ItemKind.GITLAB_PROJECT));
        when(items.find(1L, 8L))
                .thenReturn(Optional.of(new IndexedItem(root, false)))
                .thenReturn(Optional.of(new IndexedItem(root, true)));
        reads(owner, root);
        when(stops.stopAgain(1L, owner, 5L)).thenReturn(true);

        for (int attempt = 0; attempt < 2; attempt++)
            assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, owner, null))
                    .isTrue();

        verify(stops, times(2)).stopAgain(1L, owner, 5L);
        verify(monitors, times(2)).find(1L, owner, 5L);
        verify(events, times(2)).publishEvent(new RepositoryMonitoringChangedEvent(1L, owner, List.of(4L)));
        verify(stops, atLeastOnce()).kind();
        verify(stops, atLeastOnce()).projectKind();
        verifyNoMoreInteractions(stops, monitors, events);
    }

    /** The peer reads the project alone after the first replay. The second one must not stop it for the peer. */
    @Test
    void shouldReplayOnlyOnTheRecordedGroupWhenBothGroupsReadTheItem() {
        sameServer();
        var before = new ItemRef(1L, 8L, new ItemKind(ItemKind.GITLAB_PROJECT), 2L);
        var after = new ItemRef(1L, 8L, new ItemKind(ItemKind.GITLAB_PROJECT), 3L);
        when(stops.projectKind()).thenReturn(new ItemKind(ItemKind.GITLAB_PROJECT));
        when(items.find(1L, 8L))
                .thenReturn(Optional.of(new IndexedItem(before, false)))
                .thenReturn(Optional.of(new IndexedItem(after, false)));
        reads(2L, before);
        reads(3L, before);
        when(stops.stopAgain(1L, 2L, 5L)).thenReturn(true);

        for (int attempt = 0; attempt < 2; attempt++)
            assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 2L, null))
                    .isTrue();

        verify(stops, times(2)).stopAgain(1L, 2L, 5L);
        verify(events, times(2)).publishEvent(new RepositoryMonitoringChangedEvent(1L, 2L, List.of(4L)));
        verify(stops, atLeastOnce()).kind();
        verify(stops, atLeastOnce()).projectKind();
        verifyNoMoreInteractions(stops, events);
    }

    @Test
    void shouldBlockRecoveryWhenAnOldFactNamesNoneOfTheGroupsThatReadTheItem() {
        sameServer();
        var root = new ItemRef(1L, 8L, new ItemKind(ItemKind.GITLAB_PROJECT), 3L);
        when(stops.projectKind()).thenReturn(new ItemKind(ItemKind.GITLAB_PROJECT));
        when(items.find(1L, 8L)).thenReturn(Optional.of(new IndexedItem(root, false)));
        when(selections.roots(1L, null, new Long[] {4L}))
                .thenReturn(List.of(
                        new ScmItemQueryRepository.Selection(
                                1L, 2L, root.itemId(), root.kind().value()),
                        new ScmItemQueryRepository.Selection(
                                1L, 3L, root.itemId(), root.kind().value())));

        assertThatIllegalStateException()
                .isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null, null));
        verify(stops, never()).stopAgain(anyLong(), anyLong(), anyLong());
        verifyNoInteractions(events, unused);
    }

    @Test
    void shouldRecoverTheUniqueImportWhenTheFactDoesNotNameItsConnection() {
        sameServer();
        var root = new ItemRef(1L, 8L, new ItemKind(ItemKind.GITLAB_PROJECT), 2L);
        when(stops.projectKind()).thenReturn(new ItemKind(ItemKind.GITLAB_PROJECT));
        when(items.find(1L, 8L)).thenReturn(Optional.of(new IndexedItem(root, false)));
        when(selections.roots(1L, null, new Long[] {4L}))
                .thenReturn(List.of(new ScmItemQueryRepository.Selection(
                        1L, 2L, root.itemId(), root.kind().value())));
        when(stops.stopAgain(1L, 2L, 5L)).thenReturn(true);

        assertThat(recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null, null))
                .isTrue();
        verify(stops).stopAgain(1L, 2L, 5L);
        verify(stops, atLeastOnce()).kind();
        verify(stops, atLeastOnce()).projectKind();
        verifyNoMoreInteractions(stops);
    }

    private void reads(long connectionId, ItemRef item) {
        when(selections.roots(1L, connectionId, new Long[] {4L}))
                .thenReturn(List.of(new ScmItemQueryRepository.Selection(
                        1L, connectionId, item.itemId(), item.kind().value())));
    }

    @Test
    void shouldBlockRecoveryWhenTheNamedItemBelongsToAnotherRepository() {
        var root = new ItemRef(1L, 8L, new ItemKind(ItemKind.GITLAB_PROJECT), 2L);
        when(stops.projectKind()).thenReturn(new ItemKind(ItemKind.GITLAB_PROJECT));
        when(items.find(1L, 8L)).thenReturn(Optional.of(new IndexedItem(root, false)));

        assertThatIllegalStateException()
                .isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null, null));
        verify(stops, never()).stopAgain(anyLong(), anyLong(), anyLong());
        verifyNoInteractions(monitors, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenTheFactAndItemNameDifferentGroups() {
        var root = new ItemRef(1L, 8L, new ItemKind(ItemKind.GITLAB_PROJECT), 2L);
        when(stops.projectKind()).thenReturn(new ItemKind(ItemKind.GITLAB_PROJECT));
        when(items.find(1L, 8L)).thenReturn(Optional.of(new IndexedItem(root, false)));

        assertThatIllegalStateException()
                .isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 3L, null));
        verify(stops, never()).stopAgain(anyLong(), anyLong(), anyLong());
        verifyNoInteractions(monitors, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenAnAmbiguousProjectStillHasWork() {
        sameServer();
        stillIndexed();

        assertThatIllegalStateException()
                .isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null, null));
        verify(stops, never()).stopAgain(anyLong(), anyLong(), anyLong());
        verifyNoInteractions(monitors, events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenAMonitorCouldRestoreAccessToAnAmbiguousProject() {
        sameServer();
        when(monitors.find(1L, 3L, 5L))
                .thenReturn(Optional.of(new RepositoryMonitor(
                        10L, 1L, 3L, 5L, "group/project", List.of(), null, null, null, false, false)));

        assertThatIllegalStateException()
                .isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, null, null));
        verify(stops, never()).stopAgain(anyLong(), anyLong(), anyLong());
        verifyNoInteractions(events, unused);
    }

    @Test
    void shouldBlockRecoveryWhenTheProvenConnectionCannotStopTheProject() {
        differentServers();
        assertThatIllegalStateException()
                .isThrownBy(() -> recovery.removeStoppedProjectAgain(1L, 4L, 8L, 5L, 2L, null));
        verify(stops).stopAgain(1L, 2L, 5L);
        verifyNoInteractions(monitors, events, unused);
    }

    private void stillIndexed() {
        when(selections.holdsRepository(1L, 4L)).thenReturn(true);
    }

    private void sameServer() {
        when(work.repository(4L))
                .thenReturn(Optional.of(new StoredRepository(4L, 6L, 5L, "group/project", null, null)));
        when(providers.findId(IdentityProviderType.GITLAB, ORIGINAL)).thenReturn(Optional.of(6L));
        when(stops.kind()).thenReturn(IntegrationKind.GITLAB);
        when(connections.findAll(1L))
                .thenReturn(List.of(
                        recorded(gitLab(3L, 43L, ORIGINAL), ConnectionState.ACTIVE),
                        recorded(gitLab(2L, 42L, ORIGINAL), ConnectionState.DISCONNECTED)));
    }
}
