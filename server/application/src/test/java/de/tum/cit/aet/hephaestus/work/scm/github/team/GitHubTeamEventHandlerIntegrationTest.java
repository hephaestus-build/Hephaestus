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
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.inbox.InterruptedDelivery;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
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
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.ScopeIdResolver;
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
    private ScopeIdResolver scopeIdResolver;

    @Autowired
    private TeamRepositoryPermissionRepository permissionRepository;

    // The handler checks GitHub before its write transaction. A plain mock answers for GitHub.
    private final GitHubAccessReader accessReader = mock(GitHubAccessReader.class);
    private final RepositorySyncScope readers = mock(RepositorySyncScope.class);

    @OwnSpy
    private IdentityProviderLookup providerLookup;

    private IdentityProvider gitProvider;
    private Organization testOrganization;

    @BeforeEach
    void setUp() {
        setupTestData();
        when(accessReader.teamMatches(eq(workspaceId), eq("HephaestusTest"), anyString(), anyLong()))
                .thenAnswer(read -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return true;
                });
        handler = handler(SourceWritesFixture.over(transactionTemplate));
    }

    /** As the inbox handles an event: it knows the workspace, and no login has to name it. */
    @Override
    protected <T> void handle(ProviderEventHandler<T> handler, T payload, Instant receivedAt) {
        new IntegrationDispatchScope(workspaceId).call(() -> {
            super.handle(handler, payload, receivedAt);
            return null;
        });
    }

    private GitHubTeamEventHandler handler(SourceWrites sourceWrites) {
        return handler(sourceWrites, scopeIdResolver);
    }

    private GitHubTeamEventHandler handler(SourceWrites sourceWrites, ScopeIdResolver scopes) {
        return new GitHubTeamEventHandler(
                teamProcessor,
                scopes,
                providerLookup,
                teamRepository,
                repositoryRepository,
                permissionRepository,
                accessReader,
                new GitHubReaderRemovals(readers, repositoryRepository, providerLookup, observations),
                sourceWrites);
    }

    private void setupTestData() {
        // A GitHub server of its own, so the recorded names and ids belong to this test alone.
        gitProvider = IdentityProviderFixtures.ownGitHub(gitProviderRepository, providerLookup);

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
        workspace.setWorkspaceSlug(Unique.name("hephaestus-test"));
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setOrganizationId(testOrganization.getId());
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspaceId = required(workspaceRepository.save(workspace).getId());
    }

    @Test
    void shouldCreateTeamOnCreatedEvent() throws Exception {
        GitHubTeamEventDTO event = loadPayload("team.org.created");

        // Verify team doesn't exist initially
        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(event.team().id()), gitProviderId()))
                .isEmpty();

        handle(handler, event);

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
        handle(handler, loadPayload("team.repo.added_to_repository"));
        assertThat(storedPermission(original)).isPresent();

        handle(handler, event);
        handle(handler, event);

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
        var other = IdentityProviderFixtures.provider(
                gitProviderRepository,
                IdentityProviderType.GITHUB,
                "https://" + Unique.name("other-github") + ".example.test");
        var previous = storePreviousTeam(gitProvider, testOrganization, 111L, event);
        var sameOrganizationThere = new Organization();
        sameOrganizationThere.setNativeId(testOrganization.getNativeId());
        sameOrganizationThere.setProviderId(Objects.requireNonNull(other.getId()));
        sameOrganizationThere.setLogin(testOrganization.getLogin());
        sameOrganizationThere.setHtmlUrl(other.getServerUrl() + "/HephaestusTest");
        organizationRepository.save(sameOrganizationThere);
        var foreign = storePreviousTeam(
                other, sameOrganizationThere, required(event.team().id()), event);

        handle(handler, event);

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
        handle(handler, createEvent);

        // Load edited event
        GitHubTeamEventDTO editEvent = loadPayload("team.org.edited");

        handle(handler, editEvent);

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
        handle(handler, loadPayload("team.org.created"));
        var renamed = teamRepository
                .findByNativeIdAndProviderId(required(edited.team().id()), gitProviderId())
                .orElseThrow();

        handle(handler, edited);

        assertThat(teamRepository.findById(renamed.getId()).orElseThrow().getSlug())
                .isEqualTo(edited.team().slug());
        assertThat(teamRepository.findById(holder.getId()).orElseThrow().getSlug())
                .isEqualTo("RENAMED_" + holder.getId());
    }

    @Test
    void shouldNotLetADelayedEditTakeBackAReassignedSlug() throws Exception {
        var edited = loadPayload("team.org.edited");
        var current = storePreviousTeam(gitProvider, testOrganization, 777L, edited);
        handle(handler, loadPayload("team.org.created"));
        when(accessReader.teamMatches(
                        workspaceId,
                        "HephaestusTest",
                        edited.team().slug(),
                        required(edited.team().id())))
                .thenReturn(false);

        handle(handler, edited);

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
        handle(handler, created);
        handle(handler, loadPayload("team.org.deleted"));
        when(accessReader.teamMatches(
                        workspaceId,
                        "HephaestusTest",
                        created.team().slug(),
                        required(created.team().id())))
                .thenReturn(false);

        handle(handler, created);

        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(created.team().id()), gitProviderId()))
                .isEmpty();
    }

    @Test
    void shouldDeleteTeamOnDeletedEvent() throws Exception {
        // Given - first create the team
        GitHubTeamEventDTO createEvent = loadPayload("team.org.created");
        handle(handler, createEvent);

        // Verify it exists
        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(createEvent.team().id()), gitProviderId()))
                .isPresent();

        // Load deleted event
        GitHubTeamEventDTO deleteEvent = loadPayload("team.org.deleted");

        handle(handler, deleteEvent);

        assertThat(teamRepository.findByNativeIdAndProviderId(
                        required(deleteEvent.team().id()), gitProviderId()))
                .isEmpty();
    }

    @Test
    void shouldTakeTheTeamOffPullRequestsThatAskItWhenTheTeamIsDeleted() throws Exception {
        GitHubTeamEventDTO createEvent = loadPayload("team.org.created");
        handle(handler, createEvent);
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
                .findByNativeIdAndProviderId(998279771L, gitProviderId())
                .orElseThrow());
        PullRequest stored = pullRequestRepository.save(asking);
        stored.replaceRequestedTeams(Set.of(team), Instant.now());
        Long askingId = pullRequestRepository.save(stored).getId();

        handle(handler, loadPayload("team.org.deleted"));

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
        assertThatThrownBy(() -> handle(ended, added)).isInstanceOf(ConnectionEndedException.class);
        assertThatThrownBy(() -> handle(ended, created)).isInstanceOf(ConnectionEndedException.class);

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
        handle(handler, loadPayload("team.repo.added_to_repository"));
        WorkspaceTestFixtures.connectGitHubApp(
                connections, workspaceRepository.findById(workspaceId).orElseThrow(), Unique.id());
        githubReportsRepositoryRole("read");
        var delivery = new InterruptedDelivery(context, workspaceId);
        var suspended = inStep
                ? handler(delivery.suspendingInTheStep())
                : handler(sourceWrites, delivery.suspendingBeforeTheRead());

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

        handle(handler, loadPayload("team.repo.added_to_repository"));

        assertThat(storedPermission(team))
                .get()
                .extracting(TeamRepositoryPermission::getPermission)
                .isEqualTo(TeamRepositoryPermission.PermissionLevel.MAINTAIN);
    }

    @Test
    void shouldEndTheSharedListingWhenReconciliationDropsATeamPermission() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole("pull");
        handle(handler, loadPayload("team.repo.added_to_repository"));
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

        handle(handler, loadPayload("team.repo.added_to_repository"));

        assertThat(storedPermission(team)).isPresent();
    }

    @Test
    void shouldNotGrantTheCurrentSlugHoldersRepositoryAccessToThePreviousTeam() throws Exception {
        Team previous = storeFixtureTeam();
        handle(handler, loadPayload("team.org.created"));
        githubReportsRepositoryRole("maintain");

        handle(handler, loadPayload("team.repo.added_to_repository"));

        assertThat(storedPermission(previous)).isEmpty();
    }

    @Test
    void shouldRejectTheNewSlugHoldersRepositoryRoleBeforeTheMirrorChanges() throws Exception {
        Team previous = storeFixtureTeam();
        githubReportsRepositoryRole("maintain");
        when(accessReader.teamMatches(workspaceId, "HephaestusTest", previous.getSlug(), previous.getNativeId()))
                .thenReturn(false);

        handle(handler, loadPayload("team.repo.added_to_repository"));

        assertThat(storedPermission(previous)).isEmpty();
    }

    @Test
    void shouldEndTheReaderProofWhenGitHubConfirmsOnlyTheNewSlugHoldersAccess() throws Exception {
        var previous = storeFixtureTeam();
        handle(handler, loadPayload("team.org.created"));
        githubReportsRepositoryRole("maintain");

        handle(handler, loadPayload("team.repo.removed_from_repository"));

        assertThat(storedPermission(previous)).isEmpty();
        verify(readers).recordRepositoryReadersStale(required(gitProvider.getId()), 998279771L);
    }

    @Test
    void shouldGrantNothingWhenAnOldAdditionArrivesAfterTheAccessIsGone() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole(null);

        handle(handler, loadPayload("team.repo.added_to_repository"));

        assertThat(storedPermission(team)).isEmpty();
    }

    @Test
    void shouldLeaveARemovalToTheReconciliationEvenWhenGitHubReportsNoAccess() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole("pull");
        handle(handler, loadPayload("team.repo.added_to_repository"));
        githubReportsRepositoryRole(null);

        handle(handler, loadPayload("team.repo.removed_from_repository"));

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

        handle(handler, loadPayload("team.repo.removed_from_repository"));

        assertThat(storedPermission(team)).isEmpty();
        verify(readers).recordRepositoryReadersStale(required(gitProvider.getId()), 998279771L);
    }

    @Test
    void shouldKeepTheRepositoryAccessWhenTheOldRemovalIsDeliveredAgain() throws Exception {
        Team team = storeFixtureTeam();
        githubReportsRepositoryRole("pull");
        handle(handler, loadPayload("team.repo.added_to_repository"));

        handle(handler, loadPayload("team.repo.removed_from_repository"));

        assertThat(storedPermission(team)).isPresent();
    }

    @Test
    void shouldGrantNothingAndFailForARetryWhenGitHubCannotBeReadForAnAddition() throws Exception {
        Team team = storeFixtureTeam();
        when(accessReader.teamRepositoryRole(anyLong(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("GitHub unavailable"));
        GitHubTeamEventDTO added = loadPayload("team.repo.added_to_repository");

        assertThatThrownBy(() -> handle(handler, added)).isInstanceOf(IllegalStateException.class);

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
