package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.RepositoryConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolRootErasure;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.adapter.WorkspaceRootsAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots.Organizations;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

class ScmWorkspaceContentEraserTest extends BaseUnitTest {
    private final Organizations links = mock(Organizations.class);

    private static final long WORKSPACE_ID = 42L;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private ToolRepositories repositories;

    @Mock
    private UnusedRepositories unusedRepositories;

    @Mock
    private ToolRootErasure rootErasure;

    @Mock
    private ToolRootErasure.Step rootStep;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private ConversationContextLocks context;

    @Mock
    private WorkspaceMirrorSources sources;

    @Mock
    private RepositoryConnections settings;

    private ScmWorkspaceContentEraser eraser;

    @BeforeEach
    void setUp() {
        var roots = new WorkspaceRootsAdapter(workspaceRepository, links, mock());
        var monitors = new RepositoryMonitors(List.of(repositories));
        eraser = new ScmWorkspaceContentEraser(
                links,
                roots,
                sources,
                monitors,
                settings,
                unusedRepositories,
                List.of(rootErasure),
                eventPublisher,
                context);
        lenient()
                .when(rootErasure.begin(anyLong(), any(), anyCollection(), anyCollection()))
                .thenReturn(rootStep);
    }

    /** A workspace whose monitors read the repositories 101, 102 and so on. */
    private Workspace workspaceWithMonitors(int count) {
        Workspace workspace = newWorkspace();
        when(workspaceRepository.findByIdForUpdate(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        when(repositories.removalRepositoryIds(WORKSPACE_ID, null))
                .thenReturn(LongStream.rangeClosed(101L, 100L + count).boxed().toList());
        return workspace;
    }

    @Test
    void erase_delegatesTheCascadeToTheOrphanGuardedDeleteForEveryMonitoredRepository() {
        workspaceWithMonitors(2);

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        verify(unusedRepositories).deleteIfUnused(101L);
        verify(unusedRepositories).deleteIfUnused(102L);
    }

    /**
     * The event's listeners run in no fixed order: each finds the context fence held. An eraser that waits for another
     * removal holds no fence yet.
     */
    @Test
    void erase_publishesTheDerivedRowEventBeforeDroppingTheItemsItPointsAt() {
        workspaceWithMonitors(1);

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        InOrder order = inOrder(workspaceRepository, unusedRepositories, context, repositories, eventPublisher);
        order.verify(workspaceRepository).findByIdForUpdate(WORKSPACE_ID);
        order.verify(unusedRepositories).lockForRemoval(List.of(101L));
        order.verify(context).exclude(List.of(WORKSPACE_ID));
        order.verify(repositories).clear(WORKSPACE_ID, null);
        order.verify(eventPublisher).publishEvent(new ScmMirrorErasedEvent(WORKSPACE_ID, null, List.of(101L)));
        order.verify(unusedRepositories).deleteIfUnused(101L);
    }

    @Test
    void erase_releasesTheRepositoryItemsItKeptForStoppedProjectsBeforeTheOrphanCheck() {
        workspaceWithMonitors(1);
        when(sources.repositoryIds(WORKSPACE_ID, null)).thenReturn(List.of(300L, 101L));

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        InOrder order = inOrder(eventPublisher, unusedRepositories);
        order.verify(eventPublisher).publishEvent(new ScmMirrorErasedEvent(WORKSPACE_ID, null, List.of(101L, 300L)));
        order.verify(unusedRepositories).deleteIfUnused(101L);
        order.verify(unusedRepositories).deleteIfUnused(300L);
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldEraseTheMirrorOfEveryCodeHostAndOfNoOtherTool(IntegrationKind kind) {
        assertThat(eraser.covers(kind))
                .isEqualTo(IntegrationKind.GITHUB.equals(kind) || IntegrationKind.GITLAB.equals(kind));
    }

    @Test
    void shouldEraseTheMirrorOnlyUnderTheContextFenceWhenAConnectionEnds() {
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "group-99", 7L);
        doThrow(new IllegalStateException("no fence")).when(context).requireExcluded(WORKSPACE_ID);

        assertThatThrownBy(() -> eraser.erase(ref)).hasMessage("no fence");
        verifyNoInteractions(unusedRepositories, eventPublisher);

        doNothing().when(context).requireExcluded(WORKSPACE_ID);
        Workspace workspace = newWorkspace();
        when(workspaceRepository.findByIdForUpdate(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        workspace.setMembershipConnectionId(3L);
        when(links.organizationOf(workspace)).thenReturn(Optional.of(17L));
        when(sources.repositoryIds(WORKSPACE_ID, 7L)).thenReturn(List.of(101L));

        eraser.erase(ref);

        verify(links).release(WORKSPACE_ID, 7L);
        verify(settings).erase(WORKSPACE_ID, 7L);
        verify(eventPublisher).publishEvent(new ScmMirrorErasedEvent(WORKSPACE_ID, 7L, List.of(101L)));
        verify(repositories).clear(WORKSPACE_ID, 7L);
        verify(unusedRepositories).deleteIfUnused(101L);
    }

    /** A tool reads what hangs on a root while the repositories exist, and deletes it when they are gone. */
    @Test
    void shouldEraseTheRootsAroundTheRepositoriesAndNameThoseThatTheWorkspaceStillUses() {
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITHUB, WORKSPACE_ID, "100", 7L);
        when(workspaceRepository.findByIdForUpdate(WORKSPACE_ID)).thenReturn(Optional.of(newWorkspace()));
        when(links.release(WORKSPACE_ID, 7L)).thenReturn(List.of(17L));
        when(sources.repositoryIds(WORKSPACE_ID, 7L)).thenReturn(List.of(101L));
        when(sources.repositoryIds(WORKSPACE_ID, null)).thenReturn(List.of(102L));

        eraser.erase(ref);

        var order = inOrder(rootErasure, repositories, unusedRepositories, rootStep);
        order.verify(rootErasure).begin(WORKSPACE_ID, 7L, List.of(17L), List.of(101L));
        order.verify(repositories).clear(WORKSPACE_ID, 7L);
        order.verify(unusedRepositories).deleteIfUnused(101L);
        order.verify(rootStep).finish(List.of(102L));
    }

    /** Connections takes the context fence between the two steps. */
    @Test
    void shouldWaitForOtherRemovalsBeforeTheContextFenceWhenAConnectionEnds() {
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "group-99", 7L);
        when(sources.repositoryIds(WORKSPACE_ID, 7L)).thenReturn(List.of(101L, 300L));

        eraser.hold(ref);

        verify(unusedRepositories).lockForRemoval(List.of(101L, 300L));
        verifyNoInteractions(context, eventPublisher);
    }

    @Test
    void erase_onMissingWorkspace_isASilentNoOp() {
        when(workspaceRepository.findByIdForUpdate(WORKSPACE_ID)).thenReturn(Optional.empty());

        eraser.eraseWorkspaceScmMirror(WORKSPACE_ID);

        verifyNoInteractions(eventPublisher, unusedRepositories, rootErasure);
    }

    private static Workspace newWorkspace() {
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        return workspace;
    }
}
