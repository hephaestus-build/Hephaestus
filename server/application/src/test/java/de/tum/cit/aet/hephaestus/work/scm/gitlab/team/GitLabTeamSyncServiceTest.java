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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabOrganizationLinkService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;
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

    @Mock
    private GitLabTeamProcessor teamProcessor;

    @Mock
    private RepositoryRepository repositoryRepository;

    private GitLabTeamSyncService service;
    private ClientResponseField nodes;
    private ClientResponseField groupId;
    private ClientResponseField pageInfo;
    private GraphQlClient.RequestSpec request;
    private HttpGraphQlClient client;
    private ClientGraphQlResponse response;
    private Team team;
    private ConnectionFencingToken connection = GRANT.connection();

    @BeforeEach
    void setUp() {
        service = service(mock(GitLabUserService.class));
        lenient()
                .when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));
        lenient().when(responseHandler.isWholePage(any(), anyString())).thenReturn(true);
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
        response = mock(ClientGraphQlResponse.class);
        groupId = mock(ClientResponseField.class);
        lenient().when(groupId.getValue()).thenReturn("gid://gitlab/Group/7");
        lenient().when(response.field("group.id")).thenReturn(groupId);
        nodes = mock(ClientResponseField.class);
        lenient().when(nodes.toEntityList(GitLabGroupMemberResponse.class)).thenReturn(List.of());
        lenient().when(response.field("group.groupMembers.nodes")).thenReturn(nodes);
        pageInfo = mock(ClientResponseField.class);
        lenient().when(pageInfo.toEntity(GitLabPageInfo.class)).thenReturn(new GitLabPageInfo(false, null));
        lenient().when(response.field("group.groupMembers.pageInfo")).thenReturn(pageInfo);
        client = mock(HttpGraphQlClient.class);
        request = mock(GraphQlClient.RequestSpec.class);
        lenient().when(client.documentName("GetGroupMembers")).thenReturn(request);
        when(request.variable(anyString(), any())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.just(response));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "gid://gitlab/Group/8")
    void shouldStoreNoTeamWhenAnotherOrNoGroupAnswersOnThePath(@Nullable String answeredId) {
        when(organizationLinkService.connectedGroupId(anyLong())).thenReturn(Optional.of(7L));
        when(organizationLinkService.connectedOrganization(7L, PROVIDER_ID))
                .thenReturn(Optional.of(new Organization()));
        when(graphQlClientProvider.forScope(anyLong(), any())).thenReturn(client);
        when(client.documentName(anyString())).thenReturn(request);
        when(groupId.getValue()).thenReturn(answeredId);
        ClientResponseField group = mock(ClientResponseField.class);
        lenient()
                .when(group.toEntity(GitLabDescendantGroupResponse.class))
                .thenReturn(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/8", ROOT, "Another", null, "https://gitlab.com/" + ROOT, null, null));
        lenient().when(response.field("group")).thenReturn(group);
        ClientResponseField subgroups = mock(ClientResponseField.class);
        lenient()
                .when(subgroups.toEntityList(GitLabDescendantGroupResponse.class))
                .thenReturn(List.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/9",
                        ROOT + "/sub",
                        "Sub",
                        null,
                        "https://gitlab.com/" + ROOT + "/sub",
                        "private",
                        new GitLabDescendantGroupResponse.ParentRef("gid://gitlab/Group/8", ROOT))));
        lenient().when(response.field("group.descendantGroups.nodes")).thenReturn(subgroups);
        lenient().when(response.field("group.descendantGroups.pageInfo")).thenReturn(pageInfo);

        var result = service.syncTeamsForGroup(GRANT.workspaceId(), ROOT);

        assertThat(result).isEqualTo(new GitLabTeamSyncService.Result(0, false));
        verifyNoInteractions(teamProcessor);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRemoveAnUnlistedTeamOnlyWhileThePathIsStillThatOfTheGroup(boolean stillThePath) {
        when(organizationLinkService.connectedGroupId(anyLong())).thenReturn(Optional.of(7L));
        when(organizationLinkService.connectedOrganization(7L, PROVIDER_ID)).thenReturn(Optional.of(course()));
        when(graphQlClientProvider.forScope(anyLong(), any())).thenReturn(client);
        when(client.documentName(anyString())).thenReturn(request);
        ClientResponseField group = mock(ClientResponseField.class);
        when(group.toEntity(GitLabDescendantGroupResponse.class))
                .thenReturn(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/7", ROOT, "Course", null, "https://gitlab.com/" + ROOT, null, null));
        when(response.field("group")).thenReturn(group);
        ClientResponseField subgroups = mock(ClientResponseField.class);
        when(response.field("group.descendantGroups.nodes")).thenReturn(subgroups);
        when(response.field("group.descendantGroups.pageInfo")).thenReturn(pageInfo);
        Team unlisted = new Team();
        unlisted.setNativeId(9L);
        unlisted.setProviderId(PROVIDER_ID);
        when(teamRepository.findAllByOrganizationIdAndProviderId(5L, PROVIDER_ID))
                .thenAnswer(invocation -> {
                    if (!stillThePath) {
                        // Another group got the path at this moment, so the listed teams can be its teams.
                        when(organizationLinkService.groupWriteProviderId(anyLong(), anyString()))
                                .thenReturn(Optional.empty());
                    }
                    return List.of(team, unlisted);
                });

        service.syncTeamsForGroup(GRANT.workspaceId(), ROOT);

        verify(teamProcessor, times(stillThePath ? 1 : 0)).delete(9L, PROVIDER_ID);
    }

    private static Organization course() {
        Organization course = new Organization();
        course.setId(5L);
        course.setProviderId(PROVIDER_ID);
        return course;
    }

    /** The client asks each read several times during an outage, so a pass over every team would wait for each of them. */
    @Test
    void shouldStopReadingMembersAfterTheSecondTeamWhenGitLabIsDown() {
        listSubteams(20);
        var asked = new ArrayList<String>();
        answerMembers(path -> {
            asked.add(path);
            return false;
        });

        var result = service.syncTeamsForGroup(GRANT.workspaceId(), ROOT);

        assertThat(result).isEqualTo(new GitLabTeamSyncService.Result(21, false));
        assertThat(asked).hasSize(2);
    }

    @Test
    void shouldReadTheTeamsBehindTwoNeighboursThatAlwaysFailInALaterPass() {
        listSubteams(9);
        when(teamRepository.findByNativeIdAndProviderId(anyLong(), eq(PROVIDER_ID)))
                .thenReturn(Optional.of(team));
        var answered = new HashSet<String>();
        answerMembers(path -> {
            if (path.endsWith("/team-101") || path.endsWith("/team-102")) return false;
            answered.add(path);
            return true;
        });

        for (int pass = 0; pass < 50; pass++) service.syncTeamsForGroup(GRANT.workspaceId(), ROOT);

        assertThat(answered).hasSize(8);
    }

    @Test
    void shouldReadTheTeamsAgainWhenTheTokenIsRenewedDuringTheMembers() {
        listSubteams(3);
        when(teamRepository.findByNativeIdAndProviderId(anyLong(), eq(PROVIDER_ID)))
                .thenReturn(Optional.of(team));
        var asked = new ArrayList<String>();
        answerMembers(path -> {
            asked.add(path);
            if (asked.size() == 2) connection = new ConnectionFencingToken(1L, IntegrationKind.GITLAB, 0L, 1L);
            return true;
        });

        var result = service.syncTeamsForGroup(GRANT.workspaceId(), ROOT);

        assertThat(result).isEqualTo(new GitLabTeamSyncService.Result(4, true));
        assertThat(asked.subList(2, asked.size()))
                .containsExactlyInAnyOrder(ROOT, ROOT + "/team-101", ROOT + "/team-102", ROOT + "/team-103");
    }

    @Test
    void shouldStoreTheProjectsOfAGroupWithoutAPermissionThatGitLabDoesNotName() {
        listSubteams(0);
        answerMembers(path -> true);
        Repository project = new Repository();
        project.setId(12L);
        when(repositoryRepository.findAllByOrganizationAndProvider(ROOT, 7L, PROVIDER_ID))
                .thenReturn(List.of(project));

        service.syncTeamsForGroup(GRANT.workspaceId(), ROOT);

        assertThat(team.getRepoPermissions()).singleElement().satisfies(held -> {
            assertThat(held.getRepository()).isSameAs(project);
            assertThat(held.getPermission()).isNull();
        });
    }

    /** The connected group is a team, and GitLab lists {@code count} teams below it, from {@code team-101} on. */
    private void listSubteams(int count) {
        when(organizationLinkService.connectedGroupId(anyLong())).thenReturn(Optional.of(7L));
        when(organizationLinkService.connectedOrganization(7L, PROVIDER_ID)).thenReturn(Optional.of(course()));
        when(graphQlClientProvider.forScope(anyLong(), any())).thenReturn(client);
        when(client.documentName(anyString())).thenReturn(request);
        ClientResponseField group = mock(ClientResponseField.class);
        when(group.toEntity(GitLabDescendantGroupResponse.class))
                .thenReturn(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/7", ROOT, "Course", null, "https://gitlab.com/" + ROOT, null, null));
        when(response.field("group")).thenReturn(group);
        ClientResponseField subgroups = mock(ClientResponseField.class);
        when(subgroups.toEntityList(GitLabDescendantGroupResponse.class))
                .thenReturn(LongStream.rangeClosed(101, 100 + count)
                        .mapToObj(id -> new GitLabDescendantGroupResponse(
                                "gid://gitlab/Group/" + id,
                                ROOT + "/team-" + id,
                                "Team",
                                null,
                                "https://gitlab.com/" + ROOT + "/team-" + id,
                                "private",
                                new GitLabDescendantGroupResponse.ParentRef("gid://gitlab/Group/7", ROOT)))
                        .toList());
        when(response.field("group.descendantGroups.nodes")).thenReturn(subgroups);
        when(response.field("group.descendantGroups.pageInfo")).thenReturn(pageInfo);
    }

    /** GitLab is down for the members of each group whose path {@code answers} refuses, and names no member otherwise. */
    private void answerMembers(Predicate<String> answers) {
        GraphQlClient.RequestSpec members = mock(GraphQlClient.RequestSpec.class);
        var asked = new AtomicReference<String>();
        var ownListing = new AtomicReference<Boolean>(false);
        when(members.variable(anyString(), any())).thenAnswer(call -> {
            if ("fullPath".equals(call.getArgument(0))) asked.set(call.getArgument(1));
            if ("relations".equals(call.getArgument(0)))
                ownListing.set(GitLabGroupMemberResponse.TEAM_RELATIONS.equals(call.getArgument(1)));
            return members;
        });
        when(client.documentName("GetGroupMembers")).thenReturn(members);
        when(members.execute()).thenAnswer(call -> {
            if (ownListing.get() && !answers.test(asked.get()))
                return Mono.error(WebClientResponseException.create(503, "", HttpHeaders.EMPTY, new byte[0], null));
            String id = asked.get().equals(ROOT) ? "7" : asked.get().replaceFirst(".*/team-", "");
            ClientResponseField askedId = mock(ClientResponseField.class);
            when(askedId.getValue()).thenReturn("gid://gitlab/Group/" + id);
            ClientGraphQlResponse page = mock(ClientGraphQlResponse.class);
            when(page.field("group.id")).thenReturn(askedId);
            when(page.field("group.groupMembers.nodes")).thenReturn(nodes);
            when(page.field("group.groupMembers.pageInfo")).thenReturn(pageInfo);
            return Mono.just(page);
        });
    }

    @Test
    void shouldListATeamsOwnAndInvitedGroupsMembersButNotInheritedOnes() {
        service.syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID);

        verify(request).variable("relations", List.of("DIRECT", "SHARED_FROM_GROUPS"));
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "null",
            value = {"gid://gitlab/Project/71,true", "gid://gitlab/Project/72,false", "null,false"})
    void shouldListTheMembersOfASubgroupOnlyWhileTheProjectIsBelowIt(@Nullable String answeredId, boolean listed) {
        when(graphQlClientProvider.forScope(eq(1L), any())).thenReturn(client);
        ClientResponseField project = mock(ClientResponseField.class);
        lenient().when(project.getValue()).thenReturn(answeredId);
        lenient().when(response.field("project.id")).thenReturn(project);
        lenient()
                .when(nodes.toEntityList(GitLabGroupMemberResponse.class))
                .thenReturn(List.of(listed(1L, "DEVELOPER", 30)));

        var members = service.listOwnGroupMembers(1L, TEAM_PATH, TEAM_PATH + "/p", 71L);

        assertThat(members.isPresent()).isEqualTo(listed);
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
        var previous = new TeamMembership(team, student, TeamMembership.Role.MEMBER);
        previous.setNativeRole("REPORTER");
        team.addMembership(previous);
        team.addMembership(new TeamMembership(team, formerMember, TeamMembership.Role.MEMBER));
        when(collaboratorRepository.findCollaboratingUsersByOrganizationAndPermissions(
                        TEAM_PATH,
                        7L,
                        PROVIDER_ID,
                        List.of(RepositoryCollaborator.Permission.WRITE, RepositoryCollaborator.Permission.TRIAGE)))
                .thenReturn(List.of(student));

        var result = service.syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID);

        assertThat(result.complete()).isTrue();
        assertThat(previous.getMembershipOrigin()).isEqualTo("PROJECT");
        assertThat(previous.getNativeRole()).isNull();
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
                        new GitLabGroupMemberResponse.GitLabAccessLevel("DEVELOPER", 30),
                        null,
                        null)));
        when(collaboratorRepository.findCollaboratingUsersByOrganizationAndPermissions(
                        anyString(), anyLong(), anyLong(), anyList()))
                .thenReturn(List.of());

        var result = service(users).syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID);

        assertThat(result.complete())
                .as("the erased member is left out and the listing stays complete")
                .isTrue();
    }

    @Test
    void shouldKeepTheHighestNativeRoleWhenTwoGrantsMapToTheSameTeamRole() {
        var users = mock(GitLabUserService.class);
        User stored = user(1L);
        var membership = new TeamMembership(team, stored, TeamMembership.Role.MEMBER);
        membership.setMembershipOrigin("PROJECT");
        team.addMembership(membership);
        when(users.findOrCreateUser(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenReturn(stored);
        when(nodes.toEntityList(GitLabGroupMemberResponse.class))
                .thenReturn(List.of(listed(1L, "REPORTER", 20), listed(1L, "DEVELOPER", 30)));

        var result = service(users).syncTeamMembers(client, GRANT, ROOT, 7L, TEAM_PATH, PROVIDER_ID);

        assertThat(result.complete()).isTrue();
        assertThat(membership.getRole()).isEqualTo(TeamMembership.Role.MEMBER);
        assertThat(membership.getNativeRole()).isEqualTo("DEVELOPER");
        assertThat(membership.getMembershipOrigin()).isNull();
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
                new GitLabGroupMemberResponse.GitLabAccessLevel(level, accessLevel),
                null,
                null);
    }

    private GitLabTeamSyncService service(GitLabUserService users) {
        return new GitLabTeamSyncService(
                teamRepository,
                mock(TeamMembershipRepository.class),
                repositoryRepository,
                graphQlClientProvider,
                responseHandler,
                teamProcessor,
                users,
                organizationLinkService,
                new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofMillis(1)),
                collaboratorRepository,
                SourceWritesFixture.over(
                        new TransactionTemplate(mock(PlatformTransactionManager.class)), () -> connection),
                null);
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        return user;
    }
}
