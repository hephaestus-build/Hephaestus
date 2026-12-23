package de.tum.cit.aet.hephaestus.work.scm.gitlab.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials.BearerConnection;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.RepositoryIdentityLookup.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabProjectResponse;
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
    private GitLabRepositoryIdentityLookup lookup;

    @BeforeEach
    void setUp() {
        lenient().when(tokens.serverUrlOf(CONFIGURED)).thenReturn(SERVER);
        lookup = new GitLabRepositoryIdentityLookup(projects, credentials, tokens);
    }

    private void storedToken() {
        when(credentials.findActiveBearerConnection(eq(WORKSPACE_ID), eq(IntegrationKind.GITLAB), any()))
                .thenAnswer(invocation -> {
                    Function<String, @Nullable String> destination = invocation.getArgument(2);
                    return Optional.ofNullable(destination.apply(CONFIGURED))
                            .map(server -> new BearerConnection(server, new BearerToken(TOKEN, null)));
                });
    }

    @Test
    void shouldSendTheStoredTokenOnlyToTheServerTheSameConnectionNames() {
        storedToken();
        GitLabProjectResponse project = mock(GitLabProjectResponse.class);
        when(project.id()).thenReturn("gid://gitlab/Project/7101");
        when(project.fullPath()).thenReturn(PATH);
        when(projects.fetchProject(WORKSPACE_ID, TOKEN, SERVER, PATH)).thenReturn(Optional.of(project));

        assertThat(lookup.resolve(WORKSPACE_ID, PATH)).contains(new RepositoryIdentity(7101L, PATH));
        verify(credentials).findActiveBearerConnection(eq(WORKSPACE_ID), eq(IntegrationKind.GITLAB), any());
        // The scope's token and server are never resolved again on their own.
        verify(projects, never()).fetchProject(anyLong(), anyString());
    }

    @Test
    void shouldAskNothingWithoutAStoredToken() {
        assertThat(lookup.resolve(WORKSPACE_ID, PATH)).isEmpty();
        verify(projects, never()).fetchProject(anyLong(), anyString(), anyString(), anyString());
        verify(projects, never()).fetchProject(anyLong(), anyString());
    }

    @Test
    void shouldConfirmNothingWhenGitLabNamesNoPath() {
        storedToken();
        GitLabProjectResponse project = mock(GitLabProjectResponse.class);
        lenient().when(project.id()).thenReturn("gid://gitlab/Project/7101");
        when(project.fullPath()).thenReturn(null);
        when(projects.fetchProject(WORKSPACE_ID, TOKEN, SERVER, PATH)).thenReturn(Optional.of(project));

        assertThat(lookup.resolve(WORKSPACE_ID, PATH)).isEmpty();
    }
}
