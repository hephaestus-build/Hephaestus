package de.tum.cit.aet.hephaestus.work.integrations.gitlab.team;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabTeamSyncServiceCanonicalReadTest {

    private static final String GROUP = "course.fixture.invalid/workshop";

    private final GitLabGraphQlClientProvider clients = mock(GitLabGraphQlClientProvider.class);
    private final GitLabGraphQlResponseHandler handler = mock(GitLabGraphQlResponseHandler.class);
    private final ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
    private final GitLabOrganizationLinkService organizationLinks = mock(GitLabOrganizationLinkService.class);
    private final GraphQlClient.RequestSpec request = mock(GraphQlClient.RequestSpec.class);
    private GitLabTeamSyncService service;

    @BeforeEach
    void setUp() {
        GitLabSyncProperties properties = mock(GitLabSyncProperties.class);
        when(properties.graphqlTimeout()).thenReturn(Duration.ofSeconds(1));
        service = new GitLabTeamSyncService(
                mock(),
                mock(),
                mock(),
                clients,
                handler,
                mock(),
                mock(),
                organizationLinks,
                properties,
                mock(),
                mock(),
                null);
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        when(clients.forScope(eq(3L), any())).thenReturn(client);
        when(client.documentName(anyString())).thenReturn(request);
        when(request.variable(anyString(), any())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.just(response));
        when(handler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));
        ClientResponseField groupId = mock(ClientResponseField.class);
        when(groupId.getValue()).thenReturn("gid://gitlab/Group/42");
        when(response.field("group.id")).thenReturn(groupId);
        when(response.field("group.groupMembers.nodes")).thenReturn(mock(ClientResponseField.class));
    }

    @Test
    void shouldWaitForAPartialAnswerWithAServerError() {
        var error = mock(ResponseError.class);
        when(error.getExtensions()).thenReturn(Map.of("code", "INTERNAL_ERROR"));
        when(response.getErrors()).thenReturn(List.of(error));
        assertThatThrownBy(() -> service.fetchMembership(3L, GROUP, 42L, 9L, true))
                .isInstanceOf(GitLabSyncException.class)
                .isInstanceOf(TransientFailure.class);
    }

    @Test
    void shouldRetryRatherThanReadAPartialMembershipAnswerAsNoMembership() {
        when(response.getErrors()).thenReturn(List.of(mock(ResponseError.class)));

        assertThatThrownBy(() -> service.fetchMembership(3L, GROUP, 42L, 9L, true))
                .isInstanceOf(GitLabSyncException.class);
    }

    @Test
    void shouldRetryWhenGitLabListsNoMembersFieldAtAll() {
        when(response.getErrors()).thenReturn(List.of());

        assertThatThrownBy(() -> service.fetchMembership(3L, GROUP, 42L, 9L, true))
                .isInstanceOf(GitLabSyncException.class);
    }

    @Test
    void shouldStoreThePathThatGitLabReportsForTheIdOfTheConnectedGroup() {
        ActiveConnection source = gitLab(7L, 42L, "https://gitlab.example.com");
        when(organizationLinks.connectedGroup(3L)).thenReturn(Optional.of(source));
        when(organizationLinks.storeGroupPath(3L, source.fencingToken(), "course/renamed"))
                .thenReturn(true);
        // GitLab can list more than it was asked for.
        listGroups(group(43L, GROUP), group(42L, "course/renamed"));

        assertThat(service.refreshGroupPath(3L)).isTrue();

        verify(request).variable("ids", List.of("gid://gitlab/Group/42"));
    }

    @Test
    void shouldKeepTheStoredPathWhenGitLabDoesNotListTheGroup() {
        when(organizationLinks.connectedGroup(3L))
                .thenReturn(Optional.of(gitLab(7L, 42L, "https://gitlab.example.com")));
        listGroups();

        assertThat(service.refreshGroupPath(3L)).isFalse();

        verify(organizationLinks, never()).storeGroupPath(anyLong(), any(), any());
    }

    @Test
    void shouldKeepTheStoredPathWithoutAReadWhileGitLabRefusesTheToken() {
        when(organizationLinks.connectedGroup(3L))
                .thenReturn(Optional.of(
                        gitLab(7L, 42L, "https://gitlab.example.com", ConnectionProblemType.CREDENTIAL_REFUSED)));

        assertThat(service.refreshGroupPath(3L)).isFalse();

        verify(clients, never()).forScope(anyLong(), any());
    }

    private void listGroups(GitLabDescendantGroupResponse... groups) {
        ClientResponseField nodes = mock(ClientResponseField.class);
        when(nodes.getValue()).thenReturn(List.of());
        when(nodes.toEntityList(GitLabDescendantGroupResponse.class)).thenReturn(List.of(groups));
        when(response.field("groups.nodes")).thenReturn(nodes);
    }

    private static GitLabDescendantGroupResponse group(long id, String path) {
        return new GitLabDescendantGroupResponse("gid://gitlab/Group/" + id, path, "group", null, null, null, null);
    }
}
