package de.tum.cit.aet.hephaestus.work.scm.workspace.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermissionRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.workspace.team.TeamService;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The workspace's team settings, written through the operations that the team administration page uses. */
@Tag("integration")
class WorkspaceTeamSettingsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private TeamService teams;

    @Autowired
    private OrganizationMembershipRepository organizationMemberships;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private LabelRepository labelRepository;

    @Autowired
    private WorkspaceTeamSettingsRepository teamSettingsRepository;

    @Autowired
    private WorkspaceTeamSettingsService teamSettingsService;

    @Autowired
    private WorkspaceTeamRepositorySettingsRepository repositorySettingsRepository;

    @Autowired
    private WorkspaceTeamLabelFilterRepository labelFilterRepository;

    @Autowired
    private RepositoryToMonitorRepository monitorRepository;

    @Autowired
    private TeamRepositoryPermissionRepository permissionRepository;

    @Autowired
    private TeamMembershipRepository membershipRepository;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private JdbcTemplate jdbc;

    private final AtomicLong nativeIds = new AtomicLong(200_000);

    private Workspace workspace;
    private Team team;
    private Repository repository;
    private Label label;

    @BeforeEach
    void setUp() {
        User owner = persistUser("team-settings-owner-" + System.nanoTime());
        String org = "team-settings-org-" + System.nanoTime();
        workspace = createWorkspace("team-settings-" + System.nanoTime(), "Team settings", org, AccountType.ORG, owner);
        // The organization has another login than the workspace stored.
        String login = org + "-now";
        workspace = workspaceRepository.save(workspace);
        team = createTeam("platform", login);
        repository = createRepository(org + "/service");
        label = createLabel("backend", repository);
        connectActivitySource(workspace, ensureGitHubProvider());
        WorkspaceTestFixtures.linkOrganization(workspace, organization(login).getId());
        monitor(workspace, repository);
        ensureAdminMembership(workspace);
    }

    @Test
    @WithAdminUser
    void shouldNotFindARepositoryThatOnlyAnotherWorkspaceMonitors() {
        User otherOwner = persistUser("team-settings-other-" + System.nanoTime());
        String otherOrg = "team-settings-other-org-" + System.nanoTime();
        Workspace other = createWorkspace(
                "team-settings-other-" + System.nanoTime(), "Other", otherOrg, AccountType.ORG, otherOwner);
        connectActivitySource(other, ensureGitHubProvider());
        Repository unmonitored = createRepository(otherOrg + "/private");
        Label unmonitoredLabel = createLabel("bug", unmonitored);
        monitor(other, unmonitored);
        permissionRepository.save(
                new TeamRepositoryPermission(team, unmonitored, TeamRepositoryPermission.PermissionLevel.READ));
        // A filter that an earlier version stored for that repository.
        labelFilterRepository.save(new WorkspaceTeamLabelFilter(workspace.getId(), team, unmonitoredLabel));

        webTestClient
                .put()
                .uri(
                        "/workspaces/{slug}/teams/{teamId}/labels/{labelId}",
                        workspace.getWorkspaceSlug(),
                        team.getId(),
                        unmonitoredLabel.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        webTestClient
                .patch()
                .uri(
                        "/workspaces/{slug}/teams/{teamId}/repositories/{repositoryId}/visibility",
                        workspace.getWorkspaceSlug(),
                        team.getId(),
                        unmonitored.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("hidden", true))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);

        assertThat(repositorySettingsRepository.findById(
                        new WorkspaceTeamRepositorySettings.Id(workspace.getId(), team.getId(), unmonitored.getId())))
                .isEmpty();
        assertThat(labelFilterRepository.findByIdWorkspaceIdAndIdTeamId(workspace.getId(), team.getId()))
                .extracting(filter -> filter.getLabel().getId())
                .containsExactly(unmonitoredLabel.getId());
        TeamInfoDTO listed = listedTeam();
        assertThat(listed.repositories())
                .noneSatisfy(info -> assertThat(info.id()).isEqualTo(unmonitored.getId()));
        assertThat(listed.labels()).extracting(LabelInfoDTO::id).doesNotContain(unmonitoredLabel.getId());
    }

    @Test
    @WithAdminUser
    void shouldListTeamRepositoriesThatEveryWorkspaceMemberCanRead() {
        var member = persistUser("team-repository-list-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);

        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setPrivate(true);
        repositoryRepository.saveAndFlush(repository);
        var restricted = createRepository(workspace.getAccountLogin() + "/restricted");
        var restrictedLabel = createLabel("restricted", restricted);
        var labelOnly = createRepository(workspace.getAccountLogin() + "/label-only");
        var labelOnlyFilter = createLabel("label-only", labelOnly);
        monitor(workspace, restricted);
        monitor(workspace, labelOnly);
        for (var permitted : List.of(repository, restricted)) {
            permissionRepository.save(
                    new TeamRepositoryPermission(team, permitted, TeamRepositoryPermission.PermissionLevel.READ));
        }
        for (var filter : List.of(label, restrictedLabel, labelOnlyFilter)) {
            labelFilterRepository.save(new WorkspaceTeamLabelFilter(workspace.getId(), team, filter));
        }
        WorkspaceTestFixtures.everyMemberReads(jdbc, workspace.getId(), List.of(restricted.getId(), labelOnly.getId()));

        var adminTeam = listedTeam();
        assertThat(adminTeam.repositories())
                .extracting(RepositoryInfoDTO::id)
                .containsExactlyInAnyOrder(repository.getId(), restricted.getId());
        assertThat(adminTeam.labels())
                .extracting(LabelInfoDTO::id)
                .containsExactlyInAnyOrder(label.getId(), restrictedLabel.getId(), labelOnlyFilter.getId());
        assertThat(adminTeam.repoPermissionCount()).isEqualTo(2);

        Consumer<HttpHeaders> asMember = headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(member));
        assertThat(listedTeams(asMember)).singleElement().satisfies(shown -> {
            assertThat(shown.repositories()).extracting(RepositoryInfoDTO::id).containsExactly(repository.getId());
            assertThat(shown.labels()).extracting(LabelInfoDTO::id).containsExactly(label.getId());
            assertThat(shown.repoPermissionCount()).isEqualTo(1);
        });
        webTestClient
                .get()
                .uri(
                        "/workspaces/{slug}/repositories?connectionId={source}",
                        workspace.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()))
                .headers(asMember)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1)
                .jsonPath("$[0]")
                .isEqualTo(repository.getNameWithOwner());
    }

    @Test
    @WithAdminUser
    void directoryOnlyShowsOpenWorkWithReaderAndAuthorProof() {
        var reader = persistUser("directory-reader");
        var author = persistUser("directory-author");
        var hidden = persistUser("directory-hidden-author");
        ensureMembership(workspace, reader, Membership.WorkspaceRole.MEMBER);
        ensureMembership(workspace, author, Membership.WorkspaceRole.MEMBER);
        var membership = ensureMembership(workspace, hidden, Membership.WorkspaceRole.MEMBER);
        membership.setHidden(true);
        workspaceMembershipRepository.saveAndFlush(membership);
        var restricted = createRepository(workspace.getAccountLogin() + "/private");
        for (var repo : List.of(repository, restricted)) {
            repo.setVisibility(Repository.Visibility.PRIVATE);
            repo.setPrivate(true);
            repositoryRepository.saveAndFlush(repo);
        }
        monitor(workspace, restricted);
        WorkspaceTestFixtures.everyMemberReads(jdbc, workspace.getId(), List.of(restricted.getId()));
        openChange(repository, author, 1, "OPEN");
        openChange(repository, author, 2, "CLOSED");
        openChange(repository, hidden, 3, "OPEN");
        openChange(restricted, author, 4, "OPEN");

        webTestClient
                .get()
                .uri("/workspaces/{slug}/people", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(reader)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.rosterConnectionId")
                .doesNotExist()
                .jsonPath("$.work.length()")
                .isEqualTo(1)
                .jsonPath("$.work[0].accountId")
                .isEqualTo(Long.toString(accountId(author)))
                .jsonPath("$.work[0].item.title")
                .isEqualTo("Change 1")
                .jsonPath("$.work[0].item.origin.sourceKey")
                .isEqualTo(Long.toString(WorkspaceTestFixtures.sourceId(workspace.getId())))
                .jsonPath("$.work[0].checks")
                .doesNotExist();
    }

    private void openChange(Repository repo, User author, int number, String state) {
        jdbc.update(
                """
                INSERT INTO issue (issue_type, native_id, provider_id, repository_id, number, state, is_locked,
                    comments_count, author_id, title, head_check_state, head_check_sha, head_ref_oid)
                VALUES ('PULL_REQUEST', ?, ?, ?, ?, ?, false, 0, ?, ?, 'SUCCESS', ?, ?)
                """,
                nativeIds.incrementAndGet(),
                repo.getProviderId(),
                repo.getId(),
                number,
                state,
                author.getId(),
                "Change " + number,
                "a".repeat(40),
                "b".repeat(40));
    }

    @Test
    @WithAdminUser
    void shouldListTeamsWithAConstantNumberOfReadsAndNoReadThatPairsRepositoriesWithMembers() {
        User member = staff(team, repository);
        String address = "team-member@example.test";
        member.setEmail(address);
        userRepository.saveAndFlush(member);
        var small = requests.measure(webTestClient, client -> listedTeams(client));
        String login = Objects.requireNonNull(team.getOrganizationLogin());
        Team second = createTeam("web", login);
        Team third = createTeam("data", login);
        staff(second, createRepository(login + "/web"));
        staff(third, createRepository(login + "/data"));

        var larger = requests.measure(webTestClient, client -> listedTeams(client));

        assertThat(larger.statements())
                .as("one team=%s, three teams=%s", small.statements(), larger.statements())
                .isEqualTo(small.statements());
        // One read of both collections returns a row for every pair of permission and membership.
        assertThat(larger.sql())
                .noneMatch(sql -> sql.contains("team_repository_permission") && sql.contains("team_membership"));
        for (TeamInfoDTO shown : List.of(listedTeam(), addLabel())) {
            assertThat(shown.repositories()).extracting(RepositoryInfoDTO::id).containsExactly(repository.getId());
            assertThat(shown.members()).hasSize(2);
        }
        webTestClient
                .get()
                .uri("/workspaces/{slug}/teams", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).contains(member.getLogin()).doesNotContain(address, "\"email\""));
    }

    @Test
    @WithAdminUser
    void shouldKeepOneLabelFilterWhenTheSameLabelIsAddedTwice() {
        addLabel();
        TeamInfoDTO team = addLabel();

        assertThat(team.labels()).extracting(LabelInfoDTO::id).containsExactly(label.getId());
        assertThat(labelFilterRepository.findByIdWorkspaceIdAndIdTeamId(workspace.getId(), this.team.getId()))
                .singleElement()
                .satisfies(filter -> assertThat(filter.getLabel().getId()).isEqualTo(label.getId()));
    }

    @Test
    @WithAdminUser
    void shouldDeleteTheLabelFilterWhenTheLabelIsRemoved() {
        addLabel();

        for (int attempt = 0; attempt < 2; attempt++) {
            TeamInfoDTO team = Objects.requireNonNull(webTestClient
                    .delete()
                    .uri(
                            "/workspaces/{slug}/teams/{teamId}/labels/{labelId}",
                            workspace.getWorkspaceSlug(),
                            this.team.getId(),
                            label.getId())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(TeamInfoDTO.class)
                    .returnResult()
                    .getResponseBody());

            assertThat(team.labels()).isEmpty();
            assertThat(labelFilterRepository.findByIdWorkspaceIdAndIdTeamId(workspace.getId(), this.team.getId()))
                    .isEmpty();
        }
    }

    @Test
    @WithAdminUser
    void shouldListVisibleTeamsForMembersAndAllTeamsForAdmins() {
        String organization = Objects.requireNonNull(team.getOrganizationLogin());
        Team secret = createTeam("secret", organization);
        secret.setPrivacy(Team.Privacy.SECRET);
        teamRepository.saveAndFlush(secret);
        Team child = createTeam("platform-ui", organization);
        child.setParentId(team.getId());
        teamRepository.saveAndFlush(child);
        createTeam("foreign", "another-org");
        User otherOwner = persistUser("team-list-other-owner");
        Workspace other = createWorkspace("team-list-other", "Other", "another-org", AccountType.ORG, otherOwner);
        workspaceRepository.saveAndFlush(other);
        WorkspaceTestFixtures.linkOrganization(
                other, organization("another-org").getId());
        // A setting can remain after a team moves to another organization.
        var staleSetting = new WorkspaceTeamSettings(other.getId(), team);
        staleSetting.setHidden(true);
        teamSettingsRepository.saveAndFlush(staleSetting);
        User member = persistUser("team-list-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        Consumer<HttpHeaders> asMember = headers -> headers.setBearerAuth("mock-jwt-member-" + accountId(member));
        Consumer<HttpHeaders> asAdmin = TestAuthUtils.withCurrentUser();

        setTeamHidden(true);
        assertThat(listedTeam().hidden()).isTrue();
        assertThat(listedTeams(asMember)).isEmpty();
        assertThat(listedTeams(asAdmin))
                .extracting(TeamInfoDTO::id)
                .containsExactlyInAnyOrder(team.getId(), secret.getId(), child.getId());

        setTeamHidden(false);

        assertThat(listedTeams(asMember))
                .extracting(TeamInfoDTO::id)
                .containsExactlyInAnyOrder(team.getId(), child.getId());
        assertThat(listedTeam().hidden()).isFalse();
        assertThat(teamSettingsRepository.findById(new WorkspaceTeamSettings.Id(workspace.getId(), team.getId())))
                .hasValueSatisfying(settings -> assertThat(settings.isHidden()).isFalse());
    }

    @Test
    @WithAdminUser
    void shouldListASecretTeamForTheMembersWhoAreInItUntilHidden() {
        String organization = Objects.requireNonNull(team.getOrganizationLogin());
        Team vault = secretTeam("vault", organization);
        Team vaultOpen = subteam("vault-open", organization, vault);
        Team vaultDeeper = secretTeam("vault-deeper", organization);
        vaultDeeper.setParentId(vault.getId());
        teamRepository.saveAndFlush(vaultDeeper);
        Team shut = secretTeam("shut", organization);
        Team shutInner = subteam("shut-inner", organization, shut);
        User insider = persistUser("team-list-insider");
        ensureMembership(workspace, insider, Membership.WorkspaceRole.MEMBER);
        for (Team joined : List.of(vault, shutInner)) {
            membershipRepository.save(new TeamMembership(joined, insider, TeamMembership.Role.MEMBER));
        }
        User outsider = persistUser("team-list-outsider");
        ensureMembership(workspace, outsider, Membership.WorkspaceRole.MEMBER);
        String insiderToken = "mock-jwt-member-" + accountId(insider);
        String outsiderToken = "mock-jwt-member-" + accountId(outsider);
        Consumer<HttpHeaders> asInsider = headers -> headers.setBearerAuth(insiderToken);
        Consumer<HttpHeaders> asOutsider = headers -> headers.setBearerAuth(outsiderToken);
        List<Long> all = Stream.of(team, vault, vaultOpen, vaultDeeper, shut, shutInner)
                .map(Team::getId)
                .toList();

        assertThat(listedTeams(asInsider))
                .extracting(TeamInfoDTO::id)
                .containsExactlyInAnyOrder(team.getId(), vault.getId(), vaultOpen.getId(), shutInner.getId());
        assertThat(listedTeams(asOutsider)).extracting(TeamInfoDTO::id).containsExactly(team.getId());
        assertThat(listedTeams(TestAuthUtils.withCurrentUser()))
                .extracting(TeamInfoDTO::id)
                .containsExactlyInAnyOrderElementsOf(all);
        // No reader is pinned on this thread, so no team is theirs.
        assertThat(teamSettingsService.getExcludedTeamIds(
                        workspace.getId(),
                        Objects.requireNonNull(WorkspaceTestFixtures.organizationOf(workspace)),
                        true))
                .containsExactlyInAnyOrder(
                        vault.getId(), vaultOpen.getId(), vaultDeeper.getId(), shut.getId(), shutInner.getId());

        teamSettingsService.updateTeamVisibility(workspace.getId(), vault.getId(), true);
        teamSettingsService.updateTeamVisibility(workspace.getId(), shut.getId(), true);

        assertThat(listedTeams(asInsider)).extracting(TeamInfoDTO::id).containsExactly(team.getId());
        assertThat(listedTeams(TestAuthUtils.withCurrentUser()))
                .extracting(TeamInfoDTO::id)
                .containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    @WithAdminUser
    void shouldOmitAHiddenContributorFromBothRostersWhenTheyNeverJoined() {
        var hidden = persistUser("hidden-contributor");
        var visible = persistUser("visible-contributor");
        var objection = Membership.ofContributor(workspace, accountId(hidden));
        objection.setHidden(true);
        workspaceMembershipRepository.saveAndFlush(objection);
        var organization = Objects.requireNonNull(team.getOrganization());
        for (var user : List.of(hidden, visible)) {
            organizationMemberships.upsertMembership(
                    organization.getId(), user.getId(), OrganizationMemberRole.MEMBER, "MEMBER", null);
            membershipRepository.save(new TeamMembership(team, user, TeamMembership.Role.MEMBER));
        }
        var root = teams.getRoots(workspace.getId()).getFirst();
        assertThat(root.path()).isEqualTo(organization.getLogin());
        assertThat(root.roster()).singleElement().satisfies(member -> {
            assertThat(member.user().id()).isEqualTo(visible.getId());
            assertThat(member.nativeRole()).isEqualTo("MEMBER");
            assertThat(member.origin()).isNull();
        });
        assertThat(listedTeam().roster())
                .extracting(member -> member.user().id())
                .containsExactly(visible.getId());
    }

    @Test
    @WithAdminUser
    void shouldListPrivateGitLabTeamsForMembersUntilHidden() {
        var provider = ensureGitLabProvider();
        Organization group = storeOrganization("course", Objects.requireNonNull(provider.getId()));
        group.setNativeId(42L);
        organizationRepository.saveAndFlush(group);
        workspace = createWorkspace("course", "Course", "course", AccountType.ORG, persistUser("course-owner"));
        workspaceRepository.saveAndFlush(workspace);
        connectActivitySource(workspace, provider);
        WorkspaceTestFixtures.linkOrganization(workspace, group.getId());
        ensureAdminMembership(workspace);
        team.setOrganization(group);
        team.setProviderId(provider.getId());
        team.setPrivacy(Team.Privacy.SECRET);
        team.setHtmlUrl("https://gitlab.com/course/platform");
        teamRepository.saveAndFlush(team);

        User member = persistUser("gitlab-team-list-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        String token = "mock-jwt-member-" + accountId(member);
        assertThat(listedTeams(headers -> headers.setBearerAuth(token)))
                .singleElement()
                .satisfies(node -> {
                    assertThat(node.id()).isEqualTo(team.getId());
                    assertThat(node.kind()).isEqualTo("GITLAB_SUBGROUP");
                    assertThat(node.path()).isEqualTo("course/platform");
                    assertThat(node.membershipUrl())
                            .isEqualTo("https://gitlab.com/groups/course/platform/-/group_members");
                });

        setTeamHidden(true);
        assertThat(listedTeams(headers -> headers.setBearerAuth(token))).isEmpty();

        team.setNativeId(group.getNativeId());
        teamRepository.saveAndFlush(team);
        assertThat(teams.getRoots(workspace.getId())).isEmpty();
        setTeamHidden(false);
        assertThat(teams.getRoots(workspace.getId())).singleElement().satisfies(root -> {
            assertThat(root.nativeId()).isEqualTo(group.getNativeId());
            assertThat(root.path()).isEqualTo("course");
        });
        assertThat(listedTeam().kind()).isEqualTo("GITLAB_GROUP");
    }

    @Test
    @WithAdminUser
    void shouldShowRepositoryVisibilityForTheTeamAndWorkspaceThatSetIt() {
        staff(team, repository);
        var second = createTeam("data", Objects.requireNonNull(team.getOrganizationLogin()));
        staff(second, repository);

        var other = createWorkspace(
                "other-visibility-" + System.nanoTime(),
                "Other visibility",
                "other-visibility-org",
                AccountType.ORG,
                persistUser("other-visibility-owner"));
        // A setting stored when the other workspace was bound to this organization.
        var otherSetting = new WorkspaceTeamRepositorySettings(other.getId(), second, repository);
        otherSetting.setHiddenFromContributions(true);
        repositorySettingsRepository.save(otherSetting);

        setRepositoryHidden(true);
        assertThat(listedTeams(TestAuthUtils.withCurrentUser()))
                .extracting(
                        shown -> shown.id(),
                        shown -> shown.repositories().getFirst().hiddenFromContributions())
                .containsExactlyInAnyOrder(tuple(team.getId(), true), tuple(second.getId(), false));
        assertThat(addLabel().repositories())
                .singleElement()
                .extracting(RepositoryInfoDTO::hiddenFromContributions)
                .isEqualTo(true);
        assertThat(repositorySettingsRepository.findById(
                        new WorkspaceTeamRepositorySettings.Id(workspace.getId(), team.getId(), repository.getId())))
                .hasValueSatisfying(settings ->
                        assertThat(settings.isHiddenFromContributions()).isTrue());

        setRepositoryHidden(false);
        assertThat(listedTeam().repositories())
                .singleElement()
                .extracting(RepositoryInfoDTO::hiddenFromContributions)
                .isEqualTo(false);

        assertThat(repositorySettingsRepository.findById(
                        new WorkspaceTeamRepositorySettings.Id(workspace.getId(), team.getId(), repository.getId())))
                .hasValueSatisfying(settings ->
                        assertThat(settings.isHiddenFromContributions()).isFalse());
    }

    @Test
    @WithAdminUser
    void shouldRejectMissingNullAndPrimitiveVisibilityBodiesWithoutChangingSettings() {
        for (String suffix : List.of(
                "/" + team.getId() + "/visibility",
                "/" + team.getId() + "/repositories/" + repository.getId() + "/visibility")) {
            String path = "/workspaces/" + workspace.getWorkspaceSlug() + "/teams" + suffix;
            for (String body : List.of("{}", "{\"hidden\":null}", "true")) {
                webTestClient
                        .patch()
                        .uri(path)
                        .headers(TestAuthUtils.withCurrentUser())
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchange()
                        .expectStatus()
                        .isBadRequest()
                        .expectBody(Void.class);
            }
            webTestClient
                    .patch()
                    .uri(path + "?hidden=true&hiddenFromContributions=true")
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
            webTestClient
                    .post()
                    .uri(path)
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("hidden", true))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(405)
                    .expectBody(Void.class);
        }
        assertThat(teamSettingsRepository.findById(new WorkspaceTeamSettings.Id(workspace.getId(), team.getId())))
                .isEmpty();
        assertThat(repositorySettingsRepository.findById(
                        new WorkspaceTeamRepositorySettings.Id(workspace.getId(), team.getId(), repository.getId())))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldNotAddOrRemoveALabelForAnotherWorkspacesTeam() {
        Team foreign = createTeam("foreign", "another-org");
        for (String method : List.of("PUT", "DELETE")) {
            webTestClient
                    .method(HttpMethod.valueOf(method))
                    .uri(
                            "/workspaces/{slug}/teams/{teamId}/labels/{labelId}",
                            workspace.getWorkspaceSlug(),
                            foreign.getId(),
                            label.getId())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        webTestClient
                .put()
                .uri(
                        "/workspaces/{slug}/teams/{teamId}/labels/{labelId}",
                        workspace.getWorkspaceSlug(),
                        team.getId(),
                        Long.MAX_VALUE)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(labelFilterRepository.findByIdWorkspaceIdAndIdTeamId(workspace.getId(), foreign.getId()))
                .isEmpty();
        assertThat(labelFilterRepository.findByIdWorkspaceIdAndIdTeamId(workspace.getId(), team.getId()))
                .isEmpty();
    }

    @Test
    void shouldRefuseTeamChangesFromAWorkspaceMember() {
        User member = persistUser("team-settings-member-" + System.nanoTime());
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        String token = "mock-jwt-member-" + accountId(member);
        for (String path : List.of(
                "/teams/" + team.getId() + "/visibility",
                "/teams/" + team.getId() + "/repositories/" + repository.getId() + "/visibility")) {
            webTestClient
                    .patch()
                    .uri("/workspaces/" + workspace.getWorkspaceSlug() + path)
                    .headers(headers -> headers.setBearerAuth(token))
                    .bodyValue(Map.of("hidden", true))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
        for (String method : List.of("PUT", "DELETE")) {
            webTestClient
                    .method(HttpMethod.valueOf(method))
                    .uri(
                            "/workspaces/{slug}/teams/{teamId}/labels/{labelId}",
                            workspace.getWorkspaceSlug(),
                            team.getId(),
                            label.getId())
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
        assertThat(teamSettingsRepository.findById(new WorkspaceTeamSettings.Id(workspace.getId(), team.getId())))
                .isEmpty();
        assertThat(repositorySettingsRepository.findById(
                        new WorkspaceTeamRepositorySettings.Id(workspace.getId(), team.getId(), repository.getId())))
                .isEmpty();
        assertThat(labelFilterRepository.findByIdWorkspaceIdAndIdTeamId(workspace.getId(), team.getId()))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldLeaveNoLegacyTeamOrLabelRoute() {
        webTestClient
                .get()
                .uri("/workspaces/{slug}/team", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        webTestClient
                .post()
                .uri(
                        "/workspaces/{slug}/teams/{teamId}/labels/{repositoryId}/{label}",
                        workspace.getWorkspaceSlug(),
                        team.getId(),
                        repository.getId(),
                        label.getName())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(labelFilterRepository.findByIdWorkspaceIdAndIdTeamId(workspace.getId(), team.getId()))
                .isEmpty();
    }

    private TeamInfoDTO addLabel() {
        return Objects.requireNonNull(webTestClient
                .put()
                .uri(
                        "/workspaces/{slug}/teams/{teamId}/labels/{labelId}",
                        workspace.getWorkspaceSlug(),
                        team.getId(),
                        label.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(TeamInfoDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private void setTeamHidden(boolean hidden) {
        webTestClient
                .patch()
                .uri("/workspaces/{slug}/teams/{id}/visibility", workspace.getWorkspaceSlug(), team.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("hidden", hidden))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private void setRepositoryHidden(boolean hidden) {
        webTestClient
                .patch()
                .uri(
                        "/workspaces/{slug}/teams/{teamId}/repositories/{repositoryId}/visibility",
                        workspace.getWorkspaceSlug(),
                        team.getId(),
                        repository.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("hidden", hidden))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    /** Gives a team one monitored repository and two members. */
    private User staff(Team staffed, Repository monitored) {
        if (!monitored.getId().equals(repository.getId())) monitor(workspace, monitored);
        permissionRepository.save(
                new TeamRepositoryPermission(staffed, monitored, TeamRepositoryPermission.PermissionLevel.WRITE));
        User member = persistUser("team-member-" + System.nanoTime());
        membershipRepository.save(new TeamMembership(staffed, member, TeamMembership.Role.MEMBER));
        membershipRepository.save(new TeamMembership(
                staffed, persistUser("team-maintainer-" + System.nanoTime()), TeamMembership.Role.MAINTAINER));
        return member;
    }

    private List<TeamInfoDTO> listedTeams(WebTestClient client) {
        return Objects.requireNonNull(client.get()
                .uri("/workspaces/{slug}/teams", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(TeamInfoDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private List<TeamInfoDTO> listedTeams(Consumer<HttpHeaders> reader) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{slug}/teams", workspace.getWorkspaceSlug())
                .headers(reader)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(TeamInfoDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private TeamInfoDTO listedTeam() {
        return listedTeams(TestAuthUtils.withCurrentUser()).stream()
                .filter(listed -> team.getId().equals(listed.id()))
                .findFirst()
                .orElseThrow();
    }

    private Organization organization(String login) {
        long providerId = Objects.requireNonNull(ensureGitHubProvider().getId());
        return organizationRepository
                .findByLoginIgnoreCaseAndProviderId(login, providerId)
                .orElseGet(() -> storeOrganization(login, providerId));
    }

    private Organization storeOrganization(String login, long providerId) {
        Organization organization = new Organization();
        organization.setNativeId(nativeIds.incrementAndGet());
        organization.setLogin(login);
        organization.setHtmlUrl("https://github.com/" + login);
        organization.setProviderId(providerId);
        return organizationRepository.save(organization);
    }

    private Team secretTeam(String name, String organization) {
        Team created = createTeam(name, organization);
        created.setPrivacy(Team.Privacy.SECRET);
        return teamRepository.saveAndFlush(created);
    }

    private Team subteam(String name, String organization, Team parent) {
        Team created = createTeam(name, organization);
        created.setParentId(parent.getId());
        return teamRepository.saveAndFlush(created);
    }

    private Team createTeam(String name, String organization) {
        Team created = new Team();
        created.setNativeId(nativeIds.incrementAndGet());
        created.setName(name);
        created.setSlug(name);
        created.setOrganization(organization(organization));
        created.setDescription("Team " + name);
        created.setHtmlUrl("https://github.com/orgs/" + organization + "/teams/" + name);
        created.setPrivacy(Team.Privacy.VISIBLE);
        created.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        return teamRepository.save(created);
    }

    private Repository createRepository(String nameWithOwner) {
        Repository created = new Repository();
        created.setNativeId(nativeIds.incrementAndGet());
        created.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
        created.setNameWithOwner(nameWithOwner);
        created.setHtmlUrl("https://github.com/" + nameWithOwner);
        created.setDescription("Repository " + nameWithOwner);
        created.setPushedAt(Instant.now());
        created.setCreatedAt(Instant.now());
        created.setUpdatedAt(Instant.now());
        created.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        return repositoryRepository.save(created);
    }

    private void monitor(Workspace owner, Repository monitored) {
        RepositoryToMonitor created = new RepositoryToMonitor();
        created.setWorkspaceId(owner.getId());
        WorkspaceTestFixtures.bindMonitor(created, WorkspaceTestFixtures.sourceId(owner.getId()));
        created.setNameWithOwner(monitored.getNameWithOwner());
        created.setNativeId(monitored.getNativeId());
        monitorRepository.save(created);
    }

    private Label createLabel(String name, Repository owner) {
        Label created = new Label();
        created.setNativeId(nativeIds.incrementAndGet());
        created.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        created.setName(name);
        created.setColor("0366d6");
        created.setDescription("Label " + name);
        created.setRepository(owner);
        return labelRepository.save(created);
    }
}
