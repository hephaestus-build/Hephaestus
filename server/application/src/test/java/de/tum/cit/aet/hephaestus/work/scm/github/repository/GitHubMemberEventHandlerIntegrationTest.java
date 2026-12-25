package de.tum.cit.aet.hephaestus.work.scm.github.repository;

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
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubAccessReader;
import de.tum.cit.aet.hephaestus.work.scm.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.dto.GitHubMemberEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class GitHubMemberEventHandlerIntegrationTest extends BaseIntegrationTest {

    // The handler reads GitHub's current collaborator access; a plain mock answers for GitHub.
    private final GitHubAccessReader accessReader = mock(GitHubAccessReader.class);
    private final RepositorySyncScope readers = mock(RepositorySyncScope.class);

    @OwnSpy
    private IdentityProviderLookup providerLookup;

    private GitHubMemberEventHandler handler;

    @Autowired
    private ProcessingContextFactory contextFactory;

    @Autowired
    private GitHubUserProcessor userProcessor;

    @Autowired
    private ErasedScmPeople erased;

    @Autowired
    private RepositoryCollaboratorRepository collaboratorRepository;

    @Autowired
    private SourceWrites sourceWrites;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ScopeIdResolver scopeIdResolver;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private IdentityProvider gitProvider;
    private Repository testRepository;
    private long workspaceId;

    @BeforeEach
    void setUp() {
        setupTestData();
        handler = handler(SourceWritesFixture.over(transactionTemplate));
        githubReportsCollaborator("write");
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
    private void githubReportsCollaborator(@Nullable String role) {
        when(accessReader.collaboratorRole(anyLong(), eq("HephaestusTest"), eq("TestRepository"), eq(231_938_035L)))
                .thenAnswer(read -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return Optional.ofNullable(role);
                });
    }

    private GitHubMemberEventHandler handler(SourceWrites sourceWrites) {
        return handler(sourceWrites, scopeIdResolver);
    }

    private GitHubMemberEventHandler handler(SourceWrites sourceWrites, ScopeIdResolver scopes) {
        return new GitHubMemberEventHandler(
                contextFactory,
                userProcessor,
                erased,
                collaboratorRepository,
                observations,
                scopes,
                accessReader,
                new GitHubReaderRemovals(readers, repositoryRepository, providerLookup, observations),
                sourceWrites);
    }

    private void setupTestData() {
        // A GitHub server of its own, so the recorded names and ids belong to this test alone.
        gitProvider = IdentityProviderFixtures.ownGitHub(gitProviderRepository, providerLookup);

        // Create organization
        Organization org = new Organization();
        org.setNativeId(Unique.id());
        org.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        org.setLogin("HephaestusTest");
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        org = organizationRepository.save(org);

        // Create repository
        testRepository = new Repository();
        testRepository.setNativeId(998279771L);
        testRepository.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testRepository.setName("TestRepository");
        testRepository.setNameWithOwner("HephaestusTest/TestRepository");
        testRepository.setHtmlUrl("https://github.com/HephaestusTest/TestRepository");
        testRepository.setVisibility(Repository.Visibility.PUBLIC);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setPushedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository = repositoryRepository.save(testRepository);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug(Unique.name("hephaestus-test"));
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setOrganizationId(org.getId());
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaceRepository.save(workspace);
        workspaceId = Objects.requireNonNull(workspace.getId());
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNativeId(testRepository.getNativeId());
        monitor.setNameWithOwner(testRepository.getNameWithOwner());
        monitor.setWorkspace(workspace);
        repositoryToMonitorRepository.save(monitor);
    }

    @Test
    void shouldHandleMemberAddedEvent() throws Exception {
        GitHubMemberEventDTO event = loadPayload("member.added");

        handle(handler, event);

        // Then - handler processes without error
        assertThat(event.action()).isEqualTo("added");
        // User should be created if member contains user info
        if (event.member() != null) {
            assertThat(userRepository.findByNativeIdAndProviderId(
                            required(event.member().id()), gitProviderId()))
                    .isPresent();
        }
    }

    @Test
    void shouldHandleMemberRemovedEvent() throws Exception {
        // Given - first add a member
        GitHubMemberEventDTO addEvent = loadPayload("member.added");
        if (addEvent.member() != null) {
            User member = new User();
            member.setNativeId(required(addEvent.member().id()));
            member.setProviderId(Objects.requireNonNull(gitProvider.getId()));
            member.setLogin(addEvent.member().login());
            member.setAvatarUrl(required(addEvent.member().avatarUrl()));
            member.setCreatedAt(Instant.now());
            member.setUpdatedAt(Instant.now());
            userRepository.save(member);
        }

        // Load remove event; GitHub reports the person without access
        GitHubMemberEventDTO removeEvent = loadPayload("member.removed");
        githubReportsCollaborator(null);

        handle(handler, removeEvent);

        // Then - the removal reaches the monitors' readers, though the mirror held no collaborator row for the person
        assertThat(removeEvent.action()).isEqualTo("removed");
        verify(readers)
                .recordReaderRemoved(
                        Objects.requireNonNull(gitProvider.getId()),
                        required(removeEvent.member().getDatabaseId()),
                        List.of(required(removeEvent.repository().id())));
    }

    @Test
    void shouldKeepARemovedCollaboratorRemovedWhenTheirOldAdditionIsDeliveredAgain() throws Exception {
        handle(handler, loadPayload("member.added"));
        githubReportsCollaborator(null);
        handle(handler, loadPayload("member.removed"));

        handle(handler, loadPayload("member.added"));

        assertThat(storedCollaborator()).isEmpty();
    }

    @Test
    void shouldRemoveTheStoredCollaboratorWhoWasErasedWhenGitHubStillReportsTheirAccess() throws Exception {
        handle(handler, loadPayload("member.added"));
        assertThat(storedCollaborator()).isPresent();
        databaseTestUtils.erase(gitProviderId(), "231938035", null);

        handle(handler, loadPayload("member.added"));

        assertThat(storedCollaborator()).isEmpty();
    }

    @Test
    void shouldStoreNobodyWhenAnErasedPersonWhomTheMirrorNeverHeldGetsAccess() throws Exception {
        databaseTestUtils.erase(gitProviderId(), "231938035", null);

        handle(handler, loadPayload("member.added"));

        assertThat(storedCollaborator()).isEmpty();
        assertThat(userRepository.findByNativeIdAndProviderId(231_938_035L, gitProviderId()))
                .isEmpty();
    }

    @Test
    void shouldStoreNoCollaboratorWhenTheConnectionThatReadThemHasEnded() throws Exception {
        var ended = handler(SourceWritesFixture.endedDuringTheRead(transactionTemplate));
        var added = loadPayload("member.added");

        // The inbox delivers the event again, to the connection of then.
        assertThatThrownBy(() -> handle(ended, added)).isInstanceOf(ConnectionEndedException.class);

        assertThat(storedCollaborator()).isEmpty();
        assertThat(userRepository.findByNativeIdAndProviderId(231_938_035L, gitProviderId()))
                .isEmpty();
    }

    /** The role is lower than the stored one. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreTheLowerPermissionAfterTheResumeWhenTheWorkspaceIsSuspendedMeanwhile(boolean inStep)
            throws Exception {
        handle(handler, loadPayload("member.added"));
        Workspace workspace = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, Unique.id());
        githubReportsCollaborator("read");
        var delivery = new InterruptedDelivery(context, required(workspace.getId()));
        var suspended = inStep
                ? handler(delivery.suspendingInTheStep())
                : handler(sourceWrites, delivery.suspendingBeforeTheRead());

        assertThat(delivery.handle(
                        suspended,
                        "github.HephaestusTest.TestRepository.member",
                        new ClassPathResource("github/member.edited.json").getContentAsByteArray()))
                .isEqualTo("QUEUED");
        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(RepositoryCollaborator.Permission.WRITE);

        assertThat(delivery.handleAfterTheResume(handler(sourceWrites))).isEqualTo("DONE");
        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(RepositoryCollaborator.Permission.READ);
    }

    @Test
    void shouldStoreTheLowerPermissionWithTheNewTokenWhenTheTokenIsReplacedDuringTheRead() throws Exception {
        handle(handler, loadPayload("member.added"));
        Workspace workspace = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, Unique.id());
        githubReportsCollaborator("read");
        var delivery = new InterruptedDelivery(context, required(workspace.getId()));

        assertThat(delivery.handle(
                        handler(delivery.replacingTheTokenAfterTheRead()),
                        "github.HephaestusTest.TestRepository.member",
                        new ClassPathResource("github/member.edited.json").getContentAsByteArray()))
                .isEqualTo("QUEUED");
        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(RepositoryCollaborator.Permission.WRITE);

        assertThat(delivery.handleAgain(handler(sourceWrites))).isEqualTo("DONE");
        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(RepositoryCollaborator.Permission.READ);
    }

    @Test
    void shouldStoreNobodyWhenAnUnknownPersonLosesAccess() throws Exception {
        githubReportsCollaborator(null);

        handle(handler, loadPayload("member.removed"));

        assertThat(userRepository.findByNativeIdAndProviderId(231_938_035L, gitProviderId()))
                .isEmpty();
    }

    @Test
    void shouldStoreThePermissionGitHubReportsRatherThanTheOneInTheDelivery() throws Exception {
        githubReportsCollaborator("admin");

        handle(handler, loadPayload("member.added"));

        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(RepositoryCollaborator.Permission.ADMIN);
    }

    @Test
    void shouldKeepTheCollaboratorWhenTheirOldRemovalIsDeliveredAgain() throws Exception {
        handle(handler, loadPayload("member.added"));

        handle(handler, loadPayload("member.removed"));

        assertThat(storedCollaborator()).isPresent();
    }

    /**
     * A single grant is no complete listing: after it, the stored collaborators prove nothing about who may read the
     * repository until the next complete listing. A removal only narrows, so the proof stays.
     */
    @Test
    void shouldStopProvingTheReadersWhenAGrantArrivesButNotWhenOneIsRemoved() throws Exception {
        listedNow();
        handle(handler, loadPayload("member.added"));
        assertThat(storedCollaborator()).isPresent();
        assertThat(readersListed()).as("after a grant").isFalse();

        listedNow();
        githubReportsCollaborator(null);
        handle(handler, loadPayload("member.removed"));
        assertThat(storedCollaborator()).isEmpty();
        assertThat(readersListed()).as("after a removal").isTrue();
    }

    /**
     * A grant that arrives while a complete listing holds the repository row waits for that listing, then clears its
     * time: the listing named the readers before the grant, so together they prove nothing. The time starts empty, as
     * after the update.
     */
    @Test
    void shouldClearTheTimeOfAListingThatCommitsWhileAGrantWaitsForIt() throws Exception {
        long repositoryId = Objects.requireNonNull(testRepository.getId());
        CountDownLatch stamped = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger listingBackend = new AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> listing = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                assertThat(observations.readersListed(
                                repositoryId, Instant.now(), testRepository.getReadersGeneration()))
                        .isTrue();
                listingBackend.set(
                        Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                stamped.countDown();
                try {
                    assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }));
            Future<?> grant;
            try {
                assertThat(stamped.await(30, TimeUnit.SECONDS)).isTrue();
                GitHubMemberEventDTO added = loadPayload("member.added");
                grant = executor.submit(() -> handle(handler, added));
                awaitBlockedBy(listingBackend.get(), grant);
            } finally {
                release.countDown();
            }
            listing.get(30, TimeUnit.SECONDS);
            grant.get(30, TimeUnit.SECONDS);
        }

        assertThat(storedCollaborator()).isPresent();
        assertThat(readersListed()).isFalse();
    }

    /** Until a session waits on a lock that the backend {@code pid} holds, or {@code waiting} ends without waiting. */
    private void awaitBlockedBy(int pid, Future<?> waiting) {
        Awaitility.await().atMost(20, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return waiting.isDone()
                    || Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean.class,
                            pid));
        });
    }

    private void listedNow() {
        jdbc.update(
                "UPDATE repository SET readers_listed_at = statement_timestamp() WHERE id = ?", testRepository.getId());
    }

    private boolean readersListed() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT readers_listed_at IS NOT NULL FROM repository WHERE id = ?",
                Boolean.class,
                testRepository.getId()));
    }

    @Test
    void shouldStoreAChangedPermissionWhenGitHubReportsTheChange() throws Exception {
        handle(handler, loadPayload("member.added"));
        githubReportsCollaborator("maintain");

        handle(handler, loadPayload("member.edited"));

        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(RepositoryCollaborator.Permission.MAINTAIN);
    }

    @Test
    void shouldRemoveTheCollaboratorWhenGitHubCannotBeReadForARemoval() throws Exception {
        handle(handler, loadPayload("member.added"));
        when(accessReader.collaboratorRole(anyLong(), anyString(), anyString(), anyLong()))
                .thenThrow(new IllegalStateException("GitHub unavailable"));

        handle(handler, loadPayload("member.removed"));

        assertThat(storedCollaborator()).isEmpty();
    }

    private Optional<RepositoryCollaborator> storedCollaborator() {
        Long userId = userRepository
                .findByNativeIdAndProviderId(231_938_035L, gitProviderId())
                .map(User::getId)
                .orElse(null);
        return userId == null
                ? Optional.empty()
                : collaboratorRepository.findByRepositoryIdAndUserId(testRepository.getId(), userId);
    }

    private GitHubMemberEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubMemberEventDTO.class);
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
