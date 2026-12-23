package de.tum.cit.aet.hephaestus.work.scm.gitlab.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials.BearerConnection;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryIdentity;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitLabRepositoryIdentityLookupTest extends BaseUnitTest {
    private static final long WORKSPACE_ID = 42L;
    private static final String TOKEN = "synthetic-token-stored-with-the-connection";
    private static final String CONFIGURED = "https://gitlab.example.test/";
    private static final String SERVER = "https://gitlab.example.test";
    private static final String PATH = "shared-org/private-project";

    private final GitLabProjectSyncService projects = mock(GitLabProjectSyncService.class);
    private final SourceCredentials credentials = mock(SourceCredentials.class);
    private final GitLabTokenService tokens = mock(GitLabTokenService.class);
    private final GitLabCalls gitlab = mock(GitLabCalls.class);
    private final GitLabCalls.Access access = mock(GitLabCalls.Access.class);
    private GitLabRepositoryIdentityLookup lookup;

    @BeforeEach
    void setUp() {
        lenient().when(tokens.serverUrlOf(CONFIGURED)).thenReturn(SERVER);
        lookup = new GitLabRepositoryIdentityLookup(projects, credentials, tokens, gitlab);
    }

    private void storedToken() {
        when(gitlab.ofWorkspace(WORKSPACE_ID)).thenReturn(access);
        when(credentials.findActiveBearerConnection(eq(WORKSPACE_ID), eq(IntegrationKind.GITLAB), any()))
                .thenAnswer(invocation -> {
                    Function<String, @Nullable String> destination = invocation.getArgument(2);
                    return Optional.ofNullable(destination.apply(CONFIGURED))
                            .map(server -> new BearerConnection(server, new BearerToken(TOKEN, null)));
                });
    }

    @Test
    void shouldResolveTheProjectWithTheAccessOfTheWorkspace() {
        storedToken();
        GitLabProjectResponse project = mock(GitLabProjectResponse.class);
        when(project.id()).thenReturn("gid://gitlab/Project/7101");
        when(project.fullPath()).thenReturn(PATH);
        when(projects.fetchProject(access, PATH)).thenReturn(Optional.of(project));

        assertThat(lookup.resolve(WORKSPACE_ID, PATH)).contains(new RepositoryIdentity(7101L, PATH));
        verify(credentials).findActiveBearerConnection(eq(WORKSPACE_ID), eq(IntegrationKind.GITLAB), any());
    }

    @Test
    void shouldAskNothingWithoutAStoredToken() {
        when(gitlab.ofWorkspace(WORKSPACE_ID)).thenThrow(new IllegalStateException("no stored token"));

        assertThat(lookup.resolve(WORKSPACE_ID, PATH)).isEmpty();
        verifyNoInteractions(projects, credentials);
    }

    /** The access is taken first, so a connection that replaced it before the server was checked cannot use it. */
    @Test
    void shouldTakeTheAccessBeforeItChecksTheServer() {
        when(gitlab.ofWorkspace(WORKSPACE_ID)).thenReturn(access);

        assertThat(lookup.resolve(WORKSPACE_ID, PATH)).isEmpty();

        var order = inOrder(gitlab, credentials);
        order.verify(gitlab).ofWorkspace(WORKSPACE_ID);
        order.verify(credentials).findActiveBearerConnection(eq(WORKSPACE_ID), eq(IntegrationKind.GITLAB), any());
        verifyNoInteractions(projects);
    }

    @Test
    void shouldConfirmNothingWhenGitLabNamesNoPath() {
        storedToken();
        GitLabProjectResponse project = mock(GitLabProjectResponse.class);
        lenient().when(project.id()).thenReturn("gid://gitlab/Project/7101");
        when(project.fullPath()).thenReturn(null);
        when(projects.fetchProject(access, PATH)).thenReturn(Optional.of(project));

        assertThat(lookup.resolve(WORKSPACE_ID, PATH)).isEmpty();
    }
}
