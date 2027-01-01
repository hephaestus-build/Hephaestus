package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GitLabRepositoryIdentityLookupTest extends BaseUnitTest {
    private static final ConnectionFencingToken GRANT = new ConnectionFencingToken(7L, IntegrationKind.GITLAB, 0L, 0L);
    private static final long WORKSPACE_ID = 42L;
    private static final String PATH = "shared-org/private-project";

    private final GitLabProjectSyncService projects = mock(GitLabProjectSyncService.class);
    private final GitLabCalls gitlab = mock(GitLabCalls.class);
    private final GitLabCalls.Access access = mock(GitLabCalls.Access.class);
    private final GitLabRepositoryIdentityLookup lookup = new GitLabRepositoryIdentityLookup(projects, gitlab);

    @Test
    void shouldResolveTheProjectWithTheAccessOfTheWorkspace() {
        when(gitlab.ofWorkspace(WORKSPACE_ID, GRANT)).thenReturn(access);
        GitLabProjectResponse project = mock(GitLabProjectResponse.class);
        when(project.id()).thenReturn("gid://gitlab/Project/7101");
        when(project.fullPath()).thenReturn(PATH);
        when(projects.fetchProject(access, PATH)).thenReturn(Optional.of(project));

        assertThat(lookup.resolve(WORKSPACE_ID, GRANT, PATH)).contains(new RepositoryIdentity(7101L, PATH));
    }

    @Test
    void shouldAskNothingWithoutAStoredToken() {
        when(gitlab.ofWorkspace(WORKSPACE_ID, GRANT)).thenThrow(new IllegalStateException("no stored token"));

        assertThat(lookup.resolve(WORKSPACE_ID, GRANT, PATH)).isEmpty();
        verifyNoInteractions(projects);
    }

    @Test
    void shouldConfirmNothingWhenGitLabNamesNoPath() {
        when(gitlab.ofWorkspace(WORKSPACE_ID, GRANT)).thenReturn(access);
        GitLabProjectResponse project = mock(GitLabProjectResponse.class);
        lenient().when(project.id()).thenReturn("gid://gitlab/Project/7101");
        when(project.fullPath()).thenReturn(null);
        when(projects.fetchProject(access, PATH)).thenReturn(Optional.of(project));

        assertThat(lookup.resolve(WORKSPACE_ID, GRANT, PATH)).isEmpty();
    }
}
