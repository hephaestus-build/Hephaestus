package de.tum.cit.aet.hephaestus.work.scm.gitlab.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

class GitLabTeamSyncServiceTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 100L;
    private static final SourceGrant GRANT = SourceWritesFixture.grant(1L, IntegrationKind.GITLAB);
    private static final String ROOT = "course";
    private static final String TEAM_PATH = "course/team-1";

    @Mock
    private TeamRepository teamRepository;

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabGraphQlResponseHandler responseHandler;

    @Mock
    private GitLabOrganizationLinkService organizationLinkService;

    @Mock
    private RepositoryCollaboratorRepository collaboratorRepository;

    private GitLabTeamSyncService service;
    private ClientResponseField nodes;
    private ClientResponseField groupId;
    private ClientResponseField pageInfo;
    private GraphQlClient.RequestSpec request;
    private HttpGraphQlClient client;
    private Team team;

    @BeforeEach
    void setUp() {
        service = service(mock(GitLabUserService.class));
        when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));
        when(responseHandler.isWholePage(any(), anyString())).thenReturn(true);
        lenient()
                .when(organizationLinkService.groupWriteProviderId(anyLong(), anyString()))
                .thenReturn(Optional.of(PROVIDER_ID));
        team = new Team();
        team.setId(73L);
        team.setNativeId(7L);
        lenient()
                .when(teamRepository.findByNativeIdAndProviderId(7L, PROVIDER_ID))
                .thenReturn(Optional.of(team));

        // The team's direct listing is complete and empty.
        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        groupId = mock(ClientResponseField.class);
        when(groupId.getValue()).thenReturn("gid://gitlab/Group/7");
        when(response.field("group.id")).thenReturn(groupId);
        nodes = mock(ClientResponseField.class);
        when(nodes.toEntityList(GitLabGroupMemberResponse.class)).thenReturn(List.of());
        when(response.field("group.groupMembers.nodes")).thenReturn(nodes);
        pageInfo = mock(ClientResponseField.class);
        when(pageInfo.toEntity(GitLabPageInfo.class)).thenReturn(new GitLabPageInfo(false, null));
        when(response.field("group.groupMembers.pageInfo")).thenReturn(pageInfo);
        client = mock(HttpGraphQlClient.class);
        request = mock(GraphQlClient.RequestSpec.class);
        when(client.documentName("GetGroupMembers")).thenReturn(request);
        when(request.variable(anyString(), any())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.just(response));
    }

    @Test
    void shouldListATeamsOwnAndInvitedGroupsMembersButNotInheritedOnes() {
        service.syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID);

        verify(request).variable("relations", List.of("DIRECT", "SHARED_FROM_GROUPS"));
    }

    @Test
    void shouldDiscardAllPagesWhenTheTeamPathChangesHandsDuringPagination() {
        team.addMembership(new TeamMembership(team, user(1L), TeamMembership.Role.MEMBER));
        when(pageInfo.toEntity(GitLabPageInfo.class))
                .thenReturn(new GitLabPageInfo(true, "next"), new GitLabPageInfo(false, null));
        when(groupId.getValue()).thenReturn("gid://gitlab/Group/7", "gid://gitlab/Group/8");

        var result = service.syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID);

        assertThat(result.complete()).isFalse();
        assertThat(team.getMemberships()).hasSize(1);
        verify(request).variable("after", "next");
    }

    @Test
    void shouldKeepAProjectOnlyStudentAndDropOthersOnceBothSourcesAreRead() {
        User student = user(1L);
        User formerMember = user(2L);
        team.addMembership(new TeamMembership(team, student, TeamMembership.Role.MEMBER));
        team.addMembership(new TeamMembership(team, formerMember, TeamMembership.Role.MEMBER));
        when(collaboratorRepository.findCollaboratingUsersByOrganizationAndPermissions(
                        TEAM_PATH,
                        7L,
                        PROVIDER_ID,
                        List.of(RepositoryCollaborator.Permission.WRITE, RepositoryCollaborator.Permission.TRIAGE)))
                .thenReturn(List.of(student));

        var result = service.syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID);

        assertThat(result.complete()).isTrue();
        assertThat(team.getMemberships())
                .extracting(membership -> membership.getUser().getId())
                .containsExactly(1L);
    }

    @Test
    void shouldRemoveNobodyWhenTheCollaboratorSourceCannotBeRead() {
        User student = user(1L);
        team.addMembership(new TeamMembership(team, student, TeamMembership.Role.MEMBER));
        when(collaboratorRepository.findCollaboratingUsersByOrganizationAndPermissions(
                        anyString(), anyLong(), anyLong(), anyList()))
                .thenThrow(new DataAccessResourceFailureException("collaborators unavailable"));

        assertThatThrownBy(() -> service.syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID))
                .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(team.getMemberships())
                .extracting(membership -> membership.getUser().getId())
                .containsExactly(1L);
    }

    @Test
    void shouldChangeNothingOnceThisScopeNoLongerOwnsTheGroup() {
        team.addMembership(new TeamMembership(team, user(1L), TeamMembership.Role.MEMBER));
        when(organizationLinkService.groupWriteProviderId(anyLong(), anyString()))
                .thenReturn(Optional.empty());

        var result = service.syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID);

        assertThat(result.complete()).isFalse();
        assertThat(team.getMemberships()).hasSize(1);
    }

    /** An erasure admitted between the first check and the mirror lookup leaves no row: the listing stays complete. */
    @Test
    void shouldKeepTheListingCompleteWhenAMemberIsErasedBetweenTheCheckAndTheLookup() {
        GitLabUserService users = mock(GitLabUserService.class);
        var checks = new AtomicInteger();
        // Not erased at the first check, and erased by the time the lookup finds no row to store.
        when(users.isErased(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenAnswer(invocation -> checks.incrementAndGet() > 1);
        when(nodes.toEntityList(GitLabGroupMemberResponse.class))
                .thenReturn(List.of(new GitLabGroupMemberResponse(
                        new GitLabGroupMemberResponse.GitLabMemberUser(
                                "gid://gitlab/User/24", "late", null, null, null, false),
                        new GitLabGroupMemberResponse.GitLabAccessLevel("DEVELOPER", 30))));
        when(collaboratorRepository.findCollaboratingUsersByOrganizationAndPermissions(
                        anyString(), anyLong(), anyLong(), anyList()))
                .thenReturn(List.of());

        var result = service(users).syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID);

        assertThat(result.complete())
                .as("the erased member is left out and the listing stays complete")
                .isTrue();
    }

    @Test
    void shouldChangeNoMembershipWhenALaterListedPersonCannotBeStored() {
        GitLabUserService users = mock(GitLabUserService.class);
        User stored = user(1L);
        team.addMembership(new TeamMembership(team, stored, TeamMembership.Role.MEMBER));
        when(users.findOrCreateUser(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenReturn(stored)
                .thenReturn(null);
        when(nodes.toEntityList(GitLabGroupMemberResponse.class))
                .thenReturn(List.of(listed(1L, "MAINTAINER", 40), listed(2L, "DEVELOPER", 30)));

        var result = service(users).syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID);

        assertThat(result.complete()).isFalse();
        assertThat(team.getMemberships())
                .extracting(TeamMembership::getRole)
                .containsExactly(TeamMembership.Role.MEMBER);
    }

    private static GitLabGroupMemberResponse listed(long nativeId, String level, int accessLevel) {
        return new GitLabGroupMemberResponse(
                new GitLabGroupMemberResponse.GitLabMemberUser(
                        "gid://gitlab/User/" + nativeId, "user-" + nativeId, null, null, null, false),
                new GitLabGroupMemberResponse.GitLabAccessLevel(level, accessLevel));
    }

    private GitLabTeamSyncService service(GitLabUserService users) {
        return new GitLabTeamSyncService(
                teamRepository,
                mock(TeamMembershipRepository.class),
                mock(RepositoryRepository.class),
                graphQlClientProvider,
                responseHandler,
                mock(GitLabTeamProcessor.class),
                users,
                organizationLinkService,
                new GitLabProperties(
                        "https://gitlab.com", Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofMillis(1)),
                collaboratorRepository,
                SourceWritesFixture.over(new TransactionTemplate(mock(PlatformTransactionManager.class))),
                null);
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        return user;
    }
}
