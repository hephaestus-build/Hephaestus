package de.tum.cit.aet.hephaestus.work.scm.github.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.inbox.InterruptedDelivery;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubAccessReader;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.work.scm.github.team.dto.GitHubMembershipEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.ScopeIdResolver;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class GitHubMembershipEventHandlerIntegrationTest extends BaseIntegrationTest {

    // The handler reads GitHub's current team membership; a plain mock answers for GitHub.
    private final GitHubAccessReader accessReader = mock(GitHubAccessReader.class);
    private final RepositorySyncScope readers = mock(RepositorySyncScope.class);

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private IdentityProviderLookup providerLookup;

    @Autowired
    private RepositoryRepository repositories;

    private GitHubMembershipEventHandler handler;

    @Autowired
    private GitHubUserProcessor userProcessor;

    @Autowired
    private ErasedScmPeople erased;

    @OwnSpy
    private IdentityProviderLookup identityProviders;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private SourceWrites sourceWrites;

    @Autowired
    private ScopeIdResolver scopeIdResolver;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private TeamMembershipRepository teamMembershipRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private IdentityProvider gitProvider;
    private Organization testOrganization;
    private Team testTeam = new Team();
    private long workspaceId;

    @BeforeEach
    void setUp() {
        setupTestData();
        handler = handler(SourceWritesFixture.over(transactionTemplate));
        githubReportsTeamMember(true);
        when(accessReader.teamMatches(anyLong(), eq("HephaestusTest"), eq("hephaestussubteam"), eq(14170707L)))
                .thenAnswer(read -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return true;
                });
    }

    /** As the inbox handles an event: it knows the workspace, and no login has to name it. */
    @Override
    protected <T> void handle(ProviderEventHandler<T> handler, T payload, Instant receivedAt) {
        new IntegrationDispatchScope(workspaceId).call(() -> {
            super.handle(handler, payload, receivedAt);
            return null;
        });
    }

    /** GitHub's answer for the fixture member; it also proves the read runs with no transaction open. */
    private void githubReportsTeamMember(boolean member) {
        githubReportsTeamRole(member ? "member" : null);
    }

    private void githubReportsTeamRole(@Nullable String role) {
        when(accessReader.teamRole(anyLong(), eq("HephaestusTest"), eq("hephaestussubteam"), eq(231_938_035L)))
                .thenAnswer(read -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return Optional.ofNullable(role);
                });
    }

    private GitHubMembershipEventHandler handler(SourceWrites sourceWrites) {
        return handler(sourceWrites, scopeIdResolver);
    }

    private GitHubMembershipEventHandler handler(SourceWrites sourceWrites, ScopeIdResolver scopes) {
        return new GitHubMembershipEventHandler(
                userProcessor,
                erased,
                identityProviders,
                teamRepository,
                teamMembershipRepository,
                scopes,
                accessReader,
                new GitHubReaderRemovals(readers, repositories, providerLookup, observations),
                sourceWrites);
    }

    private void setupTestData() {
        // A GitHub server of its own, so the recorded names and ids belong to this test alone.
        gitProvider = IdentityProviderFixtures.ownGitHub(gitProviderRepository, identityProviders);

        // Create organization
        testOrganization = new Organization();
        testOrganization.setNativeId(Unique.id());
        testOrganization.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testOrganization.setLogin("HephaestusTest");
        testOrganization.setCreatedAt(Instant.now());
        testOrganization.setUpdatedAt(Instant.now());
        testOrganization.setName("Hephaestus Test");
        testOrganization.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        testOrganization = organizationRepository.save(testOrganization);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug(Unique.name("hephaestus-test"));
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setOrganizationId(testOrganization.getId());
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspaceId = Objects.requireNonNull(workspaceRepository.save(workspace).getId());
    }

    private void createTestTeam(Long teamId, String name) {
        testTeam = new Team();
        testTeam.setNativeId(teamId);
        testTeam.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testTeam.setName(name);
        testTeam.setSlug(name);
        testTeam.setHtmlUrl("https://github.com/orgs/HephaestusTest/teams/" + name);
        testTeam.setOrganization(testOrganization);
        testTeam = teamRepository.save(testTeam);
    }

    @Test
    void shouldHandleMemberAddedEvent() throws Exception {
        GitHubMembershipEventDTO event = loadPayload("membership.added");
        createTestTeam(required(event.team().id()), event.team().name());

        handle(handler, event);

        // Then - handler processes without error
        assertThat(event.action()).isEqualTo("added");
    }

    @Test
    void shouldHandleMemberRemovedEvent() throws Exception {
        GitHubMembershipEventDTO event = loadPayload("membership.removed");
        createTestTeam(required(event.team().id()), event.team().name());

        // Add a user to remove
        if (event.member() != null) {
            User member = new User();
            member.setNativeId(required(event.member().id()));
            member.setProviderId(Objects.requireNonNull(gitProvider.getId()));
            member.setLogin(event.member().login());
            member.setAvatarUrl(required(event.member().avatarUrl()));
            member.setCreatedAt(Instant.now());
            member.setUpdatedAt(Instant.now());
            userRepository.save(member);
        }

        handle(handler, event);

        // Then - handler processes without error
        assertThat(event.action()).isEqualTo("removed");
    }

    @Test
    void shouldStoreNoTeamMemberWhenTheConnectionThatReadThemHasEnded() throws Exception {
        GitHubMembershipEventDTO added = loadPayload("membership.added");
        createTestTeam(
                required(required(added.team()).id()), required(added.team()).name());

        var ended = handler(SourceWritesFixture.endedDuringTheRead(transactionTemplate));

        // The inbox delivers the event again, to the connection of then.
        assertThatThrownBy(() -> handle(ended, added)).isInstanceOf(ConnectionEndedException.class);

        assertNoMemberIsStored(added);
    }

    /** The role is lower than the stored one. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreTheLowerTeamRoleAfterTheResumeWhenTheWorkspaceIsSuspendedMeanwhile(boolean inStep)
            throws Exception {
        GitHubMembershipEventDTO added = loadPayload("membership.added");
        createTestTeam(
                required(required(added.team()).id()), required(added.team()).name());
        githubReportsTeamRole("maintainer");
        handle(handler, added);
        Workspace workspace = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, Unique.id());
        githubReportsTeamRole("member");
        var delivery = new InterruptedDelivery(context, required(workspace.getId()));
        var suspended = inStep
                ? handler(delivery.suspendingInTheStep())
                : handler(sourceWrites, delivery.suspendingBeforeTheRead());

        assertThat(delivery.handle(
                        suspended,
                        "github.HephaestusTest.?.membership",
                        new ClassPathResource("github/membership.added.json").getContentAsByteArray()))
                .isEqualTo("QUEUED");
        assertThat(storedRoles()).containsExactly(TeamMembership.Role.MAINTAINER);

        assertThat(delivery.handleAfterTheResume(handler(sourceWrites))).isEqualTo("DONE");
        assertThat(storedRoles()).containsExactly(TeamMembership.Role.MEMBER);
    }

    private List<TeamMembership.Role> storedRoles() {
        return teamRepository.findWithMembershipsById(testTeam.getId()).orElseThrow().getMemberships().stream()
                .map(TeamMembership::getRole)
                .toList();
    }

    @Test
    void shouldStoreNobodyWhenAnUnknownPersonLeavesTheTeam() throws Exception {
        GitHubMembershipEventDTO removed = loadPayload("membership.removed");
        createTestTeam(
                required(required(removed.team()).id()),
                required(removed.team()).name());
        githubReportsTeamMember(false);

        handle(removed);

        assertNoMemberIsStored(removed);
    }

    @Test
    void shouldAddAndRemoveTheMemberOfTheTeamWithGitHubsTeamId() throws Exception {
        GitHubMembershipEventDTO added = loadPayload("membership.added");
        long nativeTeamId = required(required(added.team()).id());
        createTestTeam(nativeTeamId, required(added.team()).name());
        long teamId = required(testTeam.getId());
        assertThat(teamId).as("stored and GitHub ids must differ here").isNotEqualTo(nativeTeamId);

        handle(handler, added);

        long nativeUserId = required(required(added.member()).id());
        long userId = required(userRepository
                .findByNativeIdAndProviderId(nativeUserId, required(gitProvider.getId()))
                .orElseThrow()
                .getId());
        assertThat(userId).as("stored and GitHub ids must differ here").isNotEqualTo(nativeUserId);
        assertThat(teamMembershipRepository.existsByTeam_IdAndUser_Id(teamId, userId))
                .isTrue();

        GitHubMembershipEventDTO removed = loadPayload("membership.removed");
        githubReportsTeamMember(false);
        handle(handler, removed);

        assertThat(teamMembershipRepository.existsByTeam_IdAndUser_Id(teamId, userId))
                .isFalse();
    }

    @Test
    void shouldRemoveTheStoredMembershipOfAnErasedPersonWhenGitHubStillReportsThemInTheTeam() throws Exception {
        GitHubMembershipEventDTO added = loadPayload("membership.added");
        createTestTeam(
                required(required(added.team()).id()), required(added.team()).name());
        handle(added);
        assertThat(memberIsStored(added)).isTrue();
        databaseTestUtils.erase(
                required(gitProvider.getId()),
                Long.toString(required(required(added.member()).id())),
                null);

        handle(added);

        assertThat(memberIsStored(added)).isFalse();
    }

    @Test
    void shouldStoreNobodyWhenAnErasedPersonWhomTheMirrorNeverHeldJoinsTheTeam() throws Exception {
        GitHubMembershipEventDTO added = loadPayload("membership.added");
        createTestTeam(
                required(required(added.team()).id()), required(added.team()).name());
        databaseTestUtils.erase(
                required(gitProvider.getId()),
                Long.toString(required(required(added.member()).id())),
                null);

        handle(added);

        assertNoMemberIsStored(added);
    }

    @Test
    void shouldKeepARemovedTeamMemberRemovedWhenTheirOldAdditionIsDeliveredAgain() throws Exception {
        GitHubMembershipEventDTO added = loadPayload("membership.added");
        createTestTeam(
                required(required(added.team()).id()), required(added.team()).name());
        handle(added);
        githubReportsTeamMember(false);
        handle(loadPayload("membership.removed"));

        handle(added);

        assertThat(memberIsStored(added)).isFalse();
    }

    @Test
    void shouldKeepTheTeamMemberWhenTheirOldRemovalIsDeliveredAgain() throws Exception {
        GitHubMembershipEventDTO added = loadPayload("membership.added");
        createTestTeam(
                required(required(added.team()).id()), required(added.team()).name());
        handle(added);

        handle(loadPayload("membership.removed"));

        assertThat(memberIsStored(added)).isTrue();
    }

    @Test
    void shouldStoreAConfirmedMembershipWhenTheOrganizationKeepsItsFormerLogin() throws Exception {
        var added = loadPayload("membership.added");
        createTestTeam(required(added.team().id()), added.team().slug());
        testOrganization.setLogin("FormerOrganization");
        organizationRepository.saveAndFlush(testOrganization);

        handle(added);

        assertThat(memberIsStored(added)).isTrue();
    }

    @Test
    void shouldNotGiveTheOldTeamAMembershipConfirmedForItsFormerSlug() throws Exception {
        var added = loadPayload("membership.added");
        createTestTeam(required(added.team().id()), "moved-team");
        createTestTeam(777L, added.team().slug());

        handle(added);

        assertNoMemberIsStored(added);
    }

    @Test
    void shouldRejectTheNewSlugHoldersMembershipBeforeTheMirrorChanges() throws Exception {
        var added = loadPayload("membership.added");
        createTestTeam(required(added.team().id()), added.team().slug());
        when(accessReader.teamMatches(anyLong(), eq("HephaestusTest"), eq("hephaestussubteam"), eq(14170707L)))
                .thenReturn(false);

        handle(added);

        assertThat(teamRepository
                        .findWithMembershipsById(testTeam.getId())
                        .orElseThrow()
                        .getMemberships())
                .isEmpty();
    }

    @Test
    void shouldKeepTheOriginalMembershipWhenADelayedAdditionReadsNoRoleOnTheNewTeam() throws Exception {
        var added = loadPayload("membership.added");
        createTestTeam(required(added.team().id()), added.team().slug());
        handle(added);
        assertThat(memberIsStored(added)).isTrue();
        githubReportsTeamMember(false);
        when(accessReader.teamMatches(anyLong(), eq("HephaestusTest"), eq("hephaestussubteam"), eq(14170707L)))
                .thenReturn(false);

        handle(added);

        assertThat(memberIsStored(added)).isTrue();
        verifyNoInteractions(readers);
    }

    @Test
    void shouldRemoveOnlyTheOriginalMembershipWhenGitHubConfirmsTheNewSlugHoldersRole() throws Exception {
        var added = loadPayload("membership.added");
        createTestTeam(required(added.team().id()), added.team().slug());
        handle(added);
        assertThat(memberIsStored(added)).isTrue();
        Team original = testTeam;
        original.setSlug("moved-team");
        teamRepository.saveAndFlush(original);
        createTestTeam(777L, added.team().slug());
        long providerId = required(gitProvider.getId());
        long memberId = required(added.member().id());
        var member =
                userRepository.findByNativeIdAndProviderId(memberId, providerId).orElseThrow();
        teamMembershipRepository.save(new TeamMembership(testTeam, member, TeamMembership.Role.MEMBER));

        handle(loadPayload("membership.removed"));

        assertThat(teamMembershipRepository.existsByTeam_IdAndUser_Id(original.getId(), member.getId()))
                .isFalse();
        assertThat(memberIsStored(added)).isTrue();
        verify(readers).recordReaderRemoved(eq(providerId), eq(memberId), anyCollection());
    }

    @Test
    void shouldStoreTheTeamRoleGitHubReports() throws Exception {
        GitHubMembershipEventDTO added = loadPayload("membership.added");
        createTestTeam(
                required(required(added.team()).id()), required(added.team()).name());
        githubReportsTeamRole("maintainer");

        handle(added);

        long userId = required(userRepository
                .findByNativeIdAndProviderId(231_938_035L, required(gitProvider.getId()))
                .orElseThrow()
                .getId());
        assertThat(teamMembershipRepository.findByTeam_IdAndUser_Id(required(testTeam.getId()), userId))
                .get()
                .extracting(TeamMembership::getRole)
                .isEqualTo(TeamMembership.Role.MAINTAINER);
    }

    @Test
    void shouldRemoveTheTeamMemberWhenGitHubCannotBeReadForARemoval() throws Exception {
        GitHubMembershipEventDTO added = loadPayload("membership.added");
        createTestTeam(
                required(required(added.team()).id()), required(added.team()).name());
        handle(added);
        assertThat(memberIsStored(added)).isTrue();
        testTeam.setSlug("moved-team");
        teamRepository.saveAndFlush(testTeam);
        when(accessReader.teamRole(anyLong(), anyString(), anyString(), anyLong()))
                .thenThrow(new IllegalStateException("GitHub unavailable"));

        handle(loadPayload("membership.removed"));

        assertThat(memberIsStored(added)).isFalse();
    }

    private void handle(GitHubMembershipEventDTO event) {
        handle(handler, event);
    }

    /** Neither a membership in a team of the organization nor the person. */
    private void assertNoMemberIsStored(GitHubMembershipEventDTO event) {
        long providerId = required(gitProvider.getId());
        assertThat(teamMembershipRepository.findDistinctUserIdsOfTeams(required(testOrganization.getId())))
                .isEmpty();
        assertThat(userRepository.findByNativeIdAndProviderId(
                        required(event.member().id()), providerId))
                .isEmpty();
    }

    private boolean memberIsStored(GitHubMembershipEventDTO event) {
        long userId = required(userRepository
                .findByNativeIdAndProviderId(required(required(event.member()).id()), required(gitProvider.getId()))
                .orElseThrow()
                .getId());
        return teamMembershipRepository.existsByTeam_IdAndUser_Id(required(testTeam.getId()), userId);
    }

    private GitHubMembershipEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubMembershipEventDTO.class);
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
