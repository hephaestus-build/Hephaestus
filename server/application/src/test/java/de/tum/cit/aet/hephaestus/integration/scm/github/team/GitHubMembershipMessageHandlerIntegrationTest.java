package de.tum.cit.aet.hephaestus.integration.scm.github.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.RepositoryAccessNarrowing;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.handler.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.integration.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.integration.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubAccessReader;
import de.tum.cit.aet.hephaestus.integration.scm.github.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.integration.scm.github.team.dto.GitHubMembershipEventDTO;
import de.tum.cit.aet.hephaestus.integration.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ScopeIdResolver;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class GitHubMembershipMessageHandlerIntegrationTest extends BaseIntegrationTest {

    // The handler reads GitHub's current team membership; a plain mock answers for GitHub.
    private final GitHubAccessReader accessReader = mock(GitHubAccessReader.class);
    private final RepositoryAccessNarrowing readers = mock(RepositoryAccessNarrowing.class);

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private IdentityProviderLookup providerLookup;

    @Autowired
    private RepositoryRepository repositories;

    private GitHubMembershipMessageHandler handler;

    @Autowired
    private GitHubUserProcessor userProcessor;

    @Autowired
    private ErasedScmPeople erased;

    @Autowired
    private IdentityProviderLookup identityProviders;

    @Autowired
    private ScopeIdResolver scopeIdResolver;

    @Autowired
    private EventPayloadDeserializer deserializer;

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

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        setupTestData();
        handler = new GitHubMembershipMessageHandler(
                userProcessor,
                erased,
                identityProviders,
                teamRepository,
                teamMembershipRepository,
                scopeIdResolver,
                accessReader,
                new GitHubReaderRemovals(readers, repositories, providerLookup, observations),
                deserializer,
                transactionTemplate);
        githubReportsTeamMember(true);
    }

    /** GitHub's answer for the fixture member; it also proves the read runs with no transaction open. */
    private void githubReportsTeamMember(boolean member) {
        githubReportsTeamRole(member ? "member" : null);
    }

    private void githubReportsTeamRole(@Nullable String role) {
        when(accessReader.isReadable(anyLong())).thenReturn(true);
        when(accessReader.teamRole(anyLong(), eq("HephaestusTest"), eq("hephaestussubteam"), eq(231_938_035L)))
                .thenAnswer(read -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return Optional.ofNullable(role);
                });
    }

    private void setupTestData() {
        // Create git provider
        gitProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        // Create organization
        testOrganization = new Organization();
        testOrganization.setNativeId(215361191L);
        testOrganization.setProvider(gitProvider);
        testOrganization.setLogin("HephaestusTest");
        testOrganization.setCreatedAt(Instant.now());
        testOrganization.setUpdatedAt(Instant.now());
        testOrganization.setName("Hephaestus Test");
        testOrganization.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        testOrganization = organizationRepository.save(testOrganization);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setOrganizationId(testOrganization.getId());
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspaceRepository.save(workspace);
    }

    private void createTestTeam(Long teamId, String name) {
        testTeam = new Team();
        testTeam.setNativeId(teamId);
        testTeam.setProvider(gitProvider);
        testTeam.setName(name);
        testTeam.setSlug(name);
        testTeam.setHtmlUrl("https://github.com/orgs/HephaestusTest/teams/" + name);
        testTeam.setOrganization(testOrganization.getLogin());
        testTeam = teamRepository.save(testTeam);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.key().eventType()).isEqualTo("organization.membership");
    }

    @Test
    void shouldHandleMemberAddedEvent() throws Exception {
        GitHubMembershipEventDTO event = loadPayload("membership.added");
        createTestTeam(required(event.team().id()), event.team().name());

        handler.dispatchEvent(event);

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
            member.setProvider(gitProvider);
            member.setLogin(event.member().login());
            member.setAvatarUrl(required(event.member().avatarUrl()));
            member.setCreatedAt(Instant.now());
            member.setUpdatedAt(Instant.now());
            userRepository.save(member);
        }

        handler.dispatchEvent(event);

        // Then - handler processes without error
        assertThat(event.action()).isEqualTo("removed");
    }

    @Test
    void shouldAddAndRemoveTheMemberOfTheTeamWithGitHubsTeamId() throws Exception {
        GitHubMembershipEventDTO added = loadPayload("membership.added");
        long nativeTeamId = required(required(added.team()).id());
        createTestTeam(nativeTeamId, required(added.team()).name());
        long teamId = required(testTeam.getId());
        assertThat(teamId).as("stored and GitHub ids must differ here").isNotEqualTo(nativeTeamId);

        handler.dispatchEvent(added);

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
        handler.dispatchEvent(removed);

        assertThat(teamMembershipRepository.existsByTeam_IdAndUser_Id(teamId, userId))
                .isFalse();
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
        when(accessReader.teamRole(anyLong(), anyString(), anyString(), anyLong()))
                .thenThrow(new IllegalStateException("GitHub unavailable"));

        handle(loadPayload("membership.removed"));

        assertThat(memberIsStored(added)).isFalse();
    }

    private void handle(GitHubMembershipEventDTO event) {
        handler.dispatchEvent(event);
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
