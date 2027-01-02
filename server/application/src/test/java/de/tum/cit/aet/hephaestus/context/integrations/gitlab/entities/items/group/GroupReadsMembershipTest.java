package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

/**
 * The provider lookup a member event on a connection route is applied from: only a readable empty listing proves no
 * membership.
 */
class GroupReadsMembershipTest extends BaseUnitTest {

    private static final long GROUP_ID = 501L;
    private static final long USER_ID = 42L;
    private static final String GROUP_PATH = "course/team-1";

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabGraphQlResponseHandler responseHandler;

    private final Map<String, ClientResponseField> lists = new HashMap<>();
    private GroupReads service;

    @BeforeEach
    void setUp() {
        service = new GroupReads(
                graphQlClientProvider,
                responseHandler,
                mock(GitLabOrganizationLinkService.class),
                new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofMillis(1)));
        when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));
        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        ClientResponseField groupId = mock(ClientResponseField.class);
        doReturn("gid://gitlab/Group/" + GROUP_ID).when(groupId).getValue();
        when(response.field("group.id")).thenReturn(groupId);
        for (String origin : List.of("direct", "inherited", "invited")) {
            ClientResponseField nodes = mock(ClientResponseField.class);
            // The reader stops at the first unreadable entry, so it does not always ask for all three.
            lenient().doReturn(List.of()).when(nodes).getValue();
            lenient().when(response.field("group." + origin + ".nodes")).thenReturn(nodes);
            lists.put(origin, nodes);
        }
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec request = mock(GraphQlClient.RequestSpec.class);
        when(graphQlClientProvider.forScope(eq(1L), any())).thenReturn(client);
        when(client.documentName("GetGroupMember")).thenReturn(request);
        when(request.variable(anyString(), any())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.just(response));
    }

    @Test
    void shouldReportNoMembershipWhenGitLabListsNobody() {
        assertThat(service.fetchMembership(1L, GROUP_PATH, GROUP_ID, USER_ID)).contains(List.of());
    }

    @Test
    void shouldReportEachWayIntoTheGroupWhenGitLabNamesSeveral() {
        list("inherited", member("DEVELOPER", 30));
        list("invited", member("MAINTAINER", 40));

        assertThat(service.fetchMembership(1L, GROUP_PATH, GROUP_ID, USER_ID).orElseThrow())
                .as("losing a direct grant keeps the access that the other ways still give")
                .containsExactlyInAnyOrder(
                        new GroupReads.ReportedGrant(MemberOrigin.INHERITED, "DEVELOPER", 77L, null),
                        new GroupReads.ReportedGrant(MemberOrigin.INVITED, "MAINTAINER", 77L, null));
    }

    @Test
    void shouldReportNothingWhenAListedEntryCannotBeRead() {
        list(
                "direct",
                new GitLabGroupMemberResponse(
                        null, new GitLabGroupMemberResponse.GitLabAccessLevel("DEVELOPER", 30), null, null));

        assertThatThrownBy(() -> service.fetchMembership(1L, GROUP_PATH, GROUP_ID, USER_ID))
                .as("an unreadable entry may be this user's, so it must not read as their removal")
                .isInstanceOf(GitLabSyncException.class);
    }

    private void list(String origin, GitLabGroupMemberResponse member) {
        when(Objects.requireNonNull(lists.get(origin)).toEntityList(GitLabGroupMemberResponse.class))
                .thenReturn(List.of(member));
    }

    private static GitLabGroupMemberResponse member(String level, int value) {
        return new GitLabGroupMemberResponse(
                new GitLabGroupMemberResponse.GitLabMemberUser(
                        "gid://gitlab/User/" + USER_ID, "tutor", null, null, null, null),
                new GitLabGroupMemberResponse.GitLabAccessLevel(level, value),
                new GitLabGroupMemberResponse.GitLabGrantingGroup("gid://gitlab/Group/77"),
                null);
    }
}
