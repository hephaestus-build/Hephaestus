package de.tum.cit.aet.hephaestus.work.scm.github.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.inbox.InterruptedDelivery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermissionRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubAccessReader;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.work.scm.github.team.dto.GitHubTeamEventDTO;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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

class GitHubTeamEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private SharedEventRecorder events;

    private GitHubTeamEventHandler handler;
    private Long workspaceId;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private GitHubTeamProcessor teamProcessor;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private SourceWrites sourceWrites;

    @Autowired
    private TeamRepositoryPermissionRepository permissionRepository;

    // The handler checks GitHub before its write transaction. A plain mock answers for GitHub.
    private final GitHubAccessReader accessReader = mock(GitHubAccessReader.class);
    private final RepositorySyncScope readers = mock(RepositorySyncScope.class);

    @Autowired
    private IdentityProviderLookup providerLookup;

    private IdentityProvider gitProvider;
    private Organization testOrganization;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        setupTestData();
        when(accessReader.teamMatches(eq(workspaceId), eq("HephaestusTest"), anyString(), anyLong()))
                .thenAnswer(read -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return true;
                });
        handler = handler(SourceWritesFixture.over(transactionTemplate));
    }

    private GitHubTeamEventHandler handler(SourceWrites sourceWrites) {
        return new GitHubTeamEventHandler(
                teamProcessor,
                providerLookup,
                teamRepository,
                repositoryRepository,
                permissionRepository,
                accessReader,
                new GitHubReaderRemovals(readers, repositoryRepository, providerLookup, observations),
                sourceWrites);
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
        testOrganization.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testOrganization.setLogin("HephaestusTest");
        testOrganization.setCreatedAt(Instant.now());
        testOrganization.setUpdatedAt(Instant.now());
        testOrganization.setName("Hephaestus Test");
        testOrganization.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        testOrganization = organizationRepository.save(testOrganization);

        // Create repository (needed for team-repo events)
        Repository repo = new Repository();
        repo.setNativeId(998279771L);
        repo.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        repo.setName("TestRepository");
        repo.setNameWithOwner("HephaestusTest/TestRepository");
        repo.setHtmlUrl("https://github.com/HephaestusTest/TestRepository");
        repo.setVisibility(Repository.Visibility.PUBLIC);
        repo.setDefaultBranch("main");
        repo.setCreatedAt(Instant.now());
        repo.setUpdatedAt(Instant.now());
        repo.setPushedAt(Instant.now());
        repo.setOrganization(testOrganization);
        repositoryRepository.save(repo);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspaceId = required(workspaceRepository.save(workspace).getId());
        WorkspaceTestFixtures.linkOrganization(workspace, testOrganization.getId());
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("organization.team");
    }

    @Test
    void shouldCreateTeamOnCreatedEvent() throws Exception {
        GitHubTeamEventDTO event = loadPayload("team.org.created");

        // Verify team doesn't exist initially
        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(event.team().id()), gitProviderId()))
                .isEmpty();

        handleIn(workspaceId, handler, event);

        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(event.team().id()), gitProviderId()))
                .isPresent()
                .get()
                .satisfies(team -> {
                    assertThat(team.getNativeId())
                            .isEqualTo(required(event.team().id()));
                    assertThat(team.getName()).isEqualTo(event.team().name());
                    assertThat(team.getDescription()).isEqualTo(event.team().description());
                    assertThat(events.of(
                                    ScmDomainEvent.TeamCreated.class, ScmDomainEvent.TeamCreated::teamId, team.getId()))
                            .singleElement()
                            .satisfies(created ->
                                    assertThat(created.context().scopeId()).isEqualTo(workspaceId));
                });
    }

    @Test
    void shouldKeepRepositoryAccessWithTheOriginalTeamWhenAnotherTeamReusesItsNameAndSlug() throws Exception {
        var original = storeFixtureTeam();
        var event = loadPayload("team.org.created");
        original.setName(event.team().name());
        teamRepository.saveAndFlush(original);
        githubReportsRepositoryRole("maintain");
        handleIn(workspaceId, handler, loadPayload("team.repo.added_to_repository"));
        assertThat(storedPermission(original)).isPresent();

        handleIn(workspaceId, handler, event);
        handleIn(workspaceId, handler, event);

        var replacement = teamRepository
                .findByNativeIdAndProviderId(required(event.team().id()), gitProviderId())
                .orElseThrow();
        assertThat(replacement.getId()).isNotEqualTo(original.getId());
        assertThat(replacement.getSlug()).isEqualTo(event.team().slug());
        assertThat(storedPermission(replacement)).isEmpty();
        assertThat(storedPermission(original)).isPresent();
        assertThat(teamRepository
                        .findByNativeIdAndProviderId(original.getNativeId(), gitProviderId())
                        .orElseThrow()
                        .getId())
                .isEqualTo(original.getId());
    }

    @Test
    void shouldFreeAReassignedSlugOnlyOnTheBoundGitHubInstance() throws Exception {
        var event = loadPayload("team.org.created");
        var other = gitProviderRepository.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://github.team.example.test"));
        var previous = storePreviousTeam(gitProvider, testOrganization, 111L, event);
        var sameOrganizationThere = new Organization();
        sameOrganizationThere.setNativeId(testOrganization.getNativeId());
        sameOrganizationThere.setProviderId(Objects.requireNonNull(other.getId()));
        sameOrganizationThere.setLogin(testOrganization.getLogin());
        sameOrganizationThere.setHtmlUrl("https://github.team.example.test/HephaestusTest");
        organizationRepository.save(sameOrganizationThere);
        var foreign = storePreviousTeam(
                other, sameOrganizationThere, required(event.team().id()), event);

        handleIn(workspaceId, handler, event);

        var created = teamRepository
                .findByNativeIdAndProviderId(required(event.team().id()), gitProviderId())
                .orElseThrow();
        assertThat(created.getSlug()).isEqualTo(event.team().slug());
        assertThat(teamRepository.findById(previous.getId()).orElseThrow().getSlug())
                .isEqualTo("RENAMED_" + previous.getId());
        assertThat(teamRepository.findById(foreign.getId()).orElseThrow().getName())
                .isEqualTo("Previous team");
        assertThat(teamRepository.findById(foreign.getId()).orElseThrow().getSlug())
                .isEqualTo(event.team().slug());
    }

    private Team storePreviousTeam(
            IdentityProvider provider, Organization organization, long nativeId, GitHubTeamEventDTO event) {
        var previous = new Team();
        previous.setNativeId(nativeId);
        previous.setProviderId(Objects.requireNonNull(provider.getId()));
        previous.setOrganization(organization);
        previous.setName("Previous team");
        previous.setSlug(event.team().slug());
        previous.setHtmlUrl(provider.getServerUrl() + "/orgs/"
                + event.organization().login() + "/teams/" + event.team().slug());
        return teamRepository.saveAndFlush(previous);
    }

    @Test
    void shouldUpdateTeamOnEditedEvent() throws Exception {
        // Given - first create the team
        GitHubTeamEventDTO createEvent = loadPayload("team.org.created");
        handleIn(workspaceId, handler, createEvent);

        // Load edited event
        GitHubTeamEventDTO editEvent = loadPayload("team.org.edited");

        handleIn(workspaceId, handler, editEvent);

        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(editEvent.team().id()), gitProviderId()))
                .isPresent()
                .get()
                .satisfies(team -> {
                    assertThat(team.getName()).isEqualTo(editEvent.team().name());
                    assertThat(team.getDescription()).isEqualTo(editEvent.team().description());
                    assertThat(events.of(
                                    ScmDomainEvent.TeamUpdated.class, ScmDomainEvent.TeamUpdated::teamId, team.getId()))
                            .singleElement()
                            .satisfies(updated ->
                                    assertThat(updated.context().scopeId()).isEqualTo(workspaceId));
                });
    }

    @Test
    void shouldFreeAReassignedSlugWhenTheOrganizationKeepsItsFormerLogin() throws Exception {
        var edited = loadPayload("team.org.edited");
        var holder = storePreviousTeam(gitProvider, testOrganization, 777L, edited);
        testOrganization.setLogin("FormerOrganization");
        organizationRepository.saveAndFlush(testOrganization);
        handleIn(workspaceId, handler, loadPayload("team.org.created"));
        var renamed = teamRepository
                .findByNativeIdAndProviderId(required(edited.team().id()), gitProviderId())
                .orElseThrow();

        handleIn(workspaceId, handler, edited);

        assertThat(teamRepository.findById(renamed.getId()).orElseThrow().getSlug())
                .isEqualTo(edited.team().slug());
        assertThat(teamRepository.findById(holder.getId()).orElseThrow().getSlug())
                .isEqualTo("RENAMED_" + holder.getId());
    }

    @Test
    void shouldNotLetADelayedEditTakeBackAReassignedSlug() throws Exception {
        var edited = loadPayload("team.org.edited");
        var current = storePreviousTeam(gitProvider, testOrganization, 777L, edited);
        handleIn(workspaceId, handler, loadPayload("team.org.created"));
        when(accessReader.teamMatches(
                        workspaceId,
                        "HephaestusTest",
                        edited.team().slug(),
                        required(edited.team().id())))
                .thenReturn(false);

        handleIn(workspaceId, handler, edited);

        assertThat(teamRepository.findById(current.getId()).orElseThrow().getSlug())
                .isEqualTo(edited.team().slug());
        assertThat(teamRepository
                        .findByNativeIdAndProviderId(required(edited.team().id()), gitProviderId())
                        .orElseThrow()
                        .getSlug())
                .isEqualTo("hephaestussubteam");
    }

    @Test
    void shouldNotRestoreADeletedTeamFromADelayedCreation() throws Exception {
        var created = loadPayload("team.org.created");
        handleIn(workspaceId, handler, created);
        handleIn(workspaceId, handler, loadPayload("team.org.deleted"));
        when(accessReader.teamMatches(
                        workspaceId,
                        "HephaestusTest",
                        created.team().slug(),
                        required(created.team().id())))
                .thenReturn(false);

        handleIn(workspaceId, handler, created);

        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(created.team().id()), gitProviderId()))
                .isEmpty();
    }

    @Test
    void shouldDeleteTeamOnDeletedEvent() throws Exception {
        // Given - first create the team
        GitHubTeamEventDTO createEvent = loadPayload("team.org.created");
        handleIn(workspaceId, handler, createEvent);

        // Verify it exists
        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(createEvent.team().id()), gitProviderId()))
                .isPresent();

        // Load deleted event
        GitHubTeamEventDTO deleteEvent = loadPayload("team.org.deleted");

        handleIn(workspaceId, handler, deleteEvent);

        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(deleteEvent.team().id()), gitProviderId()))
                .isEmpty();
    }

    @Test
    void shouldTakeTheTeamOffPullRequestsThatAskItWhenTheTeamIsDeleted() throws Exception {
        GitHubTeamEventDTO createEvent = loadPayload("team.org.created");
        handleIn(workspaceId, handler, createEvent);
        Team team = teamRepository
                .findByNativeIdAndProviderId(required(createEvent.team().id()), gitProviderId())
                .orElseThrow();
        PullRequest asking = new PullRequest();
        asking.setNativeId(990_001L);
        asking.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        asking.setNumber(990);
        asking.setTitle("Asks the team");
        asking.setState(Issue.State.OPEN);
        asking.setHtmlUrl("https://github.com/HephaestusTest/TestRepository/pull/990");
        asking.setRepository(repositoryRepository
                .findByNameWithOwner("HephaestusTest/TestRepository")
                .orElseThrow());
        PullRequest stored = pullRequestRepository.save(asking);
        stored.replaceRequestedTeams(Set.of(team), Instant.now());
        Long askingId = pullRequestRepository.save(stored).getId();

        handleIn(workspaceId, handler, loadPayload("team.org.deleted"));

        assertThat(teamRepository.findById(required(team.getId()))).isEmpty();
        Boolean stillAsked = transactionTemplate.execute(status -> !pullRequestRepository
                .findById(required(askingId))
                .orElseThrow()
                .getRequestedTeams()
                .isEmpty());
        assertThat(stillAsked).isFalse();
    }

    @Test
    void shouldStoreNoTeamAndNoRepositoryAccessWhenTheConnectionThatReadThemHasEnded() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole("maintain");
        var ended = handler(SourceWritesFixture.endedDuringTheRead(transactionTemplate));
        var created = loadPayload("team.org.created");

        var added = loadPayload("team.repo.added_to_repository");

        // The inbox delivers each event again, to the connection of then.
        assertThatThrownBy(() -> handleIn(workspaceId, ended, added)).isInstanceOf(ConnectionEndedException.class);
        assertThatThrownBy(() -> handleIn(workspaceId, ended, created)).isInstanceOf(ConnectionEndedException.class);

        assertThat(storedPermission(team)).isEmpty();
        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(created.team().id()), gitProviderId()))
                .isEmpty();
    }

    /** The role is lower than the stored one. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreTheLowerRepositoryRoleAfterTheResumeWhenTheWorkspaceIsSuspendedMeanwhile(boolean inStep)
            throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole("admin");
        handleIn(workspaceId, handler, loadPayload("team.repo.added_to_repository"));
        WorkspaceTestFixtures.connectGitHubApp(
                connections, workspaceRepository.findById(workspaceId).orElseThrow(), 4711L);
        githubReportsRepositoryRole("read");
        var delivery = new InterruptedDelivery(context, workspaceId);
        var suspended = inStep ? handler(delivery.suspendingInTheStep()) : handler(delivery.suspendingBeforeTheRead());

        assertThat(delivery.handle(
                        repositoryHandler(suspended),
                        "github.HephaestusTest.TestRepository.team",
                        new ClassPathResource("github/team.repo.added_to_repository.json").getContentAsByteArray()))
                .isEqualTo("QUEUED");
        assertThat(storedPermission(team))
                .get()
                .extracting(TeamRepositoryPermission::getPermission)
                .isEqualTo(TeamRepositoryPermission.PermissionLevel.ADMIN);

        assertThat(delivery.handleAfterTheResume(repositoryHandler(handler(sourceWrites))))
                .isEqualTo("DONE");
        assertThat(storedPermission(team))
                .get()
                .extracting(TeamRepositoryPermission::getPermission)
                .isEqualTo(TeamRepositoryPermission.PermissionLevel.READ);
    }

    private GitHubTeamRepositoryEventHandler repositoryHandler(GitHubTeamEventHandler delegate) {
        return new GitHubTeamRepositoryEventHandler(delegate);
    }

    @Test
    void shouldStoreTheRepositoryRoleGitHubReportsRatherThanTheOneInTheDelivery() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole("maintain");

        handleIn(workspaceId, handler, loadPayload("team.repo.added_to_repository"));

        assertThat(storedPermission(team))
                .get()
                .extracting(TeamRepositoryPermission::getPermission)
                .isEqualTo(TeamRepositoryPermission.PermissionLevel.MAINTAIN);
    }

    @Test
    void shouldEndTheSharedListingWhenReconciliationDropsATeamPermission() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole("pull");
        handleIn(workspaceId, handler, loadPayload("team.repo.added_to_repository"));
        var permission = storedPermission(team).orElseThrow();
        long provider = required(gitProvider.getId());
        var repository = repositoryRepository
                .findByNativeIdAndProviderId(998279771L, provider)
                .orElseThrow();
        transactionTemplate.executeWithoutResult(status -> assertThat(observations.readersListed(
                        required(repository.getId()), Instant.now(), repository.getReadersGeneration()))
                .isTrue());

        permissionRepository.delete(permission);

        var current = repositoryRepository
                .findByNativeIdAndProviderId(998279771L, provider)
                .orElseThrow();
        assertThat(current.getReadersListedAt()).isNull();
        assertThat(current.getReadersGeneration()).isGreaterThan(repository.getReadersGeneration() + 1);
    }

    @Test
    void shouldStoreAConfirmedRepositoryRoleWhenTheOrganizationKeepsItsFormerLogin() throws Exception {
        var team = storeFixtureTeam();
        testOrganization.setLogin("FormerOrganization");
        organizationRepository.saveAndFlush(testOrganization);
        githubReportsRepositoryRole("maintain");

        handleIn(workspaceId, handler, loadPayload("team.repo.added_to_repository"));

        assertThat(storedPermission(team)).isPresent();
    }

    @Test
    void shouldNotGrantTheCurrentSlugHoldersRepositoryAccessToThePreviousTeam() throws Exception {
        Team previous = storeFixtureTeam();
        handleIn(workspaceId, handler, loadPayload("team.org.created"));
        githubReportsRepositoryRole("maintain");

        handleIn(workspaceId, handler, loadPayload("team.repo.added_to_repository"));

        assertThat(storedPermission(previous)).isEmpty();
    }

    @Test
    void shouldRejectTheNewSlugHoldersRepositoryRoleBeforeTheMirrorChanges() throws Exception {
        Team previous = storeFixtureTeam();
        githubReportsRepositoryRole("maintain");
        when(accessReader.teamMatches(workspaceId, "HephaestusTest", previous.getSlug(), previous.getNativeId()))
                .thenReturn(false);

        handleIn(workspaceId, handler, loadPayload("team.repo.added_to_repository"));

        assertThat(storedPermission(previous)).isEmpty();
    }

    @Test
    void shouldEndTheReaderProofWhenGitHubConfirmsOnlyTheNewSlugHoldersAccess() throws Exception {
        var previous = storeFixtureTeam();
        handleIn(workspaceId, handler, loadPayload("team.org.created"));
        githubReportsRepositoryRole("maintain");

        handleIn(workspaceId, handler, loadPayload("team.repo.removed_from_repository"));

        assertThat(storedPermission(previous)).isEmpty();
        verify(readers).recordRepositoryReadersStale(required(gitProvider.getId()), 998279771L);
    }

    @Test
    void shouldGrantNothingWhenAnOldAdditionArrivesAfterTheAccessIsGone() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole(null);

        handleIn(workspaceId, handler, loadPayload("team.repo.added_to_repository"));

        assertThat(storedPermission(team)).isEmpty();
    }

    @Test
    void shouldLeaveARemovalToTheReconciliationEvenWhenGitHubReportsNoAccess() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole("pull");
        handleIn(workspaceId, handler, loadPayload("team.repo.added_to_repository"));
        githubReportsRepositoryRole(null);

        handleIn(workspaceId, handler, loadPayload("team.repo.removed_from_repository"));

        // The team may still reach the repository through a parent team; the next sync reads the whole team.
        assertThat(storedPermission(team)).isPresent();
    }

    /**
     * GitHub confirms the team lost the repository, and the mirror holds no permission row to delete. The repository's
     * reader proof still ends, so a listing that names the team's members does not stand.
     */
    @Test
    void shouldEndTheReaderProofWhenGitHubConfirmsATeamLostTheRepositoryWithoutAMirrorRow() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole(null);

        handleIn(workspaceId, handler, loadPayload("team.repo.removed_from_repository"));

        assertThat(storedPermission(team)).isEmpty();
        verify(readers).recordRepositoryReadersStale(required(gitProvider.getId()), 998279771L);
    }

    @Test
    void shouldKeepTheRepositoryAccessWhenTheOldRemovalIsDeliveredAgain() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole("pull");
        handleIn(workspaceId, handler, loadPayload("team.repo.added_to_repository"));

        handleIn(workspaceId, handler, loadPayload("team.repo.removed_from_repository"));

        assertThat(storedPermission(team)).isPresent();
    }

    @Test
    void shouldGrantNothingAndFailForARetryWhenGitHubCannotBeReadForAnAddition() throws Exception {
        Team team = storeFixtureTeam();
        when(accessReader.teamRepositoryRole(anyLong(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("GitHub unavailable"));
        GitHubTeamEventDTO added = loadPayload("team.repo.added_to_repository");

        assertThatThrownBy(() -> handleIn(workspaceId, handler, added)).isInstanceOf(IllegalStateException.class);

        assertThat(storedPermission(team)).isEmpty();
    }

    private Team storeFixtureTeam() {
        Team team = new Team();
        team.setNativeId(14170773L);
        team.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        team.setName("hephaestussubteam");
        team.setSlug("hephaestussubteam");
        team.setHtmlUrl("https://github.com/orgs/HephaestusTest/teams/hephaestussubteam");
        team.setOrganization(testOrganization);
        return teamRepository.save(team);
    }

    /** GitHub's answer for the fixture team; it also proves the read runs with no transaction open. */
    private void githubReportsRepositoryRole(@Nullable String role) {
        when(accessReader.teamRepositoryRole(
                        anyLong(),
                        eq("HephaestusTest"),
                        eq("hephaestussubteam"),
                        eq("HephaestusTest"),
                        eq("TestRepository")))
                .thenAnswer(read -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return Optional.ofNullable(role);
                });
    }

    private Optional<TeamRepositoryPermission> storedPermission(Team team) {
        Long repositoryId = repositoryRepository
                .findByNativeIdAndProviderId(998279771L, required(gitProvider.getId()))
                .orElseThrow()
                .getId();
        return permissionRepository.findByTeam_IdAndRepository_Id(team.getId(), repositoryId);
    }

    private GitHubTeamEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubTeamEventDTO.class);
    }

    private Long gitProviderId() {
        Long id = gitProvider.getId();
        assertNotNull(id);
        return id;
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
