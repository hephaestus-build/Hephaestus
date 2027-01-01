package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubAccessReader;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubMemberEventDTO;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InterruptedDelivery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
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
    private final RepositoryAccessRepository readers = mock(RepositoryAccessRepository.class);

    @Autowired
    private IdentityProviderLookup providerLookup;

    private GitHubMemberEventHandler handler;
    private long deliveryWorkspace;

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
    private ConnectedRepositoryRepository repositoryToMonitorRepository;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ProviderUserRepository userRepository;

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

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        setupTestData();
        handler = handler(SourceWritesFixture.over(transactionTemplate));
        githubReportsCollaborator("write");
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
        return new GitHubMemberEventHandler(
                contextFactory,
                userProcessor,
                erased,
                collaboratorRepository,
                observations,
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
        Organization org = new Organization();
        org.setNativeId(215361191L);
        org.setServerId(Objects.requireNonNull(gitProvider.getId()));
        org.setLogin("HephaestusTest");
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        org = organizationRepository.save(org);

        // Create repository
        testRepository = new Repository();
        testRepository.setNativeId(998279771L);
        testRepository.setServerId(Objects.requireNonNull(gitProvider.getId()));
        testRepository.setName("TestRepository");
        testRepository.setNameWithOwner("HephaestusTest/TestRepository");
        testRepository.setHtmlUrl("https://github.com/HephaestusTest/TestRepository");
        testRepository.setVisibility(Repository.Visibility.PUBLIC);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository = repositoryRepository.save(testRepository);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaceRepository.save(workspace);
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, 4711L);
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
        deliveryWorkspace = workspace.getId();
        repositoryToMonitorRepository.save(connectedRepository(
                workspace,
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                testRepository.getNameWithOwner(),
                testRepository.getNativeId()));
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("repository.member");
    }

    @Test
    void shouldHandleMemberAddedEvent() throws Exception {
        GitHubMemberEventDTO event = loadPayload("member.added");

        handleIn(deliveryWorkspace, handler, event);

        // Then - handler processes without error
        assertThat(event.action()).isEqualTo("added");
        // User should be created if member contains user info
        if (event.member() != null) {
            assertThat(userRepository.findByNativeIdAndServerId(
                            required(event.member().id()), gitServerId()))
                    .isPresent();
        }
    }

    @Test
    void shouldHandleMemberRemovedEvent() throws Exception {
        // Given - first add a member
        GitHubMemberEventDTO addEvent = loadPayload("member.added");
        if (addEvent.member() != null) {
            ProviderUser member = new ProviderUser();
            member.setNativeId(required(addEvent.member().id()));
            member.setServerId(Objects.requireNonNull(gitProvider.getId()));
            member.setLogin(addEvent.member().login());
            member.setAvatarUrl(required(addEvent.member().avatarUrl()));
            member.setCreatedAt(Instant.now());
            member.setUpdatedAt(Instant.now());
            userRepository.save(member);
        }

        // Load remove event; GitHub reports the person without access
        GitHubMemberEventDTO removeEvent = loadPayload("member.removed");
        githubReportsCollaborator(null);

        handleIn(deliveryWorkspace, handler, removeEvent);

        // Then - the removal reaches the monitors' readers, though the mirror held no collaborator row for the person
        assertThat(removeEvent.action()).isEqualTo("removed");
        verify(readers)
                .forgetReader(
                        Objects.requireNonNull(gitProvider.getId()),
                        new Long[] {removeEvent.repository().id()},
                        required(removeEvent.member().getDatabaseId()));
    }

    @Test
    void shouldKeepARemovedCollaboratorRemovedWhenTheirOldAdditionIsDeliveredAgain() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));
        githubReportsCollaborator(null);
        handleIn(deliveryWorkspace, handler, loadPayload("member.removed"));

        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));

        assertThat(storedCollaborator()).isEmpty();
    }

    @Test
    void shouldRemoveTheStoredCollaboratorWhoWasErasedWhenGitHubStillReportsTheirAccess() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));
        assertThat(storedCollaborator()).isPresent();
        databaseTestUtils.erase(gitServerId(), "231938035", null);

        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));

        assertThat(storedCollaborator()).isEmpty();
    }

    @Test
    void shouldStoreNobodyWhenAnErasedPersonWhomTheMirrorNeverHeldGetsAccess() throws Exception {
        databaseTestUtils.erase(gitServerId(), "231938035", null);

        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));

        assertThat(storedCollaborator()).isEmpty();
        assertThat(userRepository.findByNativeIdAndServerId(231_938_035L, gitServerId()))
                .isEmpty();
    }

    @Test
    void shouldStoreNoCollaboratorWhenTheConnectionThatReadThemHasEnded() throws Exception {
        var ended = handler(SourceWritesFixture.endedDuringTheRead(transactionTemplate));
        var added = loadPayload("member.added");

        // The inbox delivers the event again, to the connection of then.
        assertThatThrownBy(() -> handleIn(deliveryWorkspace, ended, added))
                .isInstanceOf(ConnectionEndedException.class);

        assertThat(storedCollaborator()).isEmpty();
        assertThat(userRepository.findByNativeIdAndServerId(231_938_035L, gitServerId()))
                .isEmpty();
    }

    /** The role is lower than the stored one. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreTheLowerPermissionAfterTheResumeWhenTheWorkspaceIsSuspendedMeanwhile(boolean inStep)
            throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));
        Workspace workspace =
                workspaceRepository.findByWorkspaceSlug("hephaestus-test").orElseThrow();
        githubReportsCollaborator("read");
        var delivery = new InterruptedDelivery(context, required(workspace.getId()));
        var suspended = inStep ? handler(delivery.suspendingInTheStep()) : handler(delivery.suspendingBeforeTheRead());

        assertThat(delivery.handle(
                        suspended,
                        "github.HephaestusTest.TestRepository.member",
                        new ClassPathResource("integrations/github/member.edited.json").getContentAsByteArray()))
                .isEqualTo("QUEUED");
        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(GHRepositoryPermission.WRITE.name());

        assertThat(delivery.handleAfterTheResume(handler(sourceWrites))).isEqualTo("DONE");
        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(GHRepositoryPermission.READ.name());
    }

    @Test
    void shouldStoreTheLowerPermissionWithTheNewTokenWhenTheTokenIsReplacedDuringTheRead() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));
        Workspace workspace =
                workspaceRepository.findByWorkspaceSlug("hephaestus-test").orElseThrow();
        githubReportsCollaborator("read");
        var delivery = new InterruptedDelivery(context, required(workspace.getId()));

        assertThat(delivery.handle(
                        handler(delivery.replacingTheTokenAfterTheRead()),
                        "github.HephaestusTest.TestRepository.member",
                        new ClassPathResource("integrations/github/member.edited.json").getContentAsByteArray()))
                .isEqualTo("QUEUED");
        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(GHRepositoryPermission.WRITE.name());

        assertThat(delivery.handleAgain(handler(sourceWrites))).isEqualTo("DONE");
        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(GHRepositoryPermission.READ.name());
    }

    @Test
    void shouldStoreNobodyWhenAnUnknownPersonLosesAccess() throws Exception {
        githubReportsCollaborator(null);

        handleIn(deliveryWorkspace, handler, loadPayload("member.removed"));

        assertThat(userRepository.findByNativeIdAndServerId(231_938_035L, gitServerId()))
                .isEmpty();
    }

    @Test
    void shouldStoreThePermissionGitHubReportsRatherThanTheOneInTheDelivery() throws Exception {
        githubReportsCollaborator("admin");

        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));

        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(GHRepositoryPermission.ADMIN.name());
    }

    @Test
    void shouldKeepTheCollaboratorWhenTheirOldRemovalIsDeliveredAgain() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));

        handleIn(deliveryWorkspace, handler, loadPayload("member.removed"));

        assertThat(storedCollaborator()).isPresent();
    }

    /**
     * A single grant is no complete listing: after it, the stored collaborators prove nothing about who may read the
     * repository until the next complete listing. A removal only narrows, so the proof stays.
     */
    @Test
    void shouldStopProvingTheReadersWhenAGrantArrivesButNotWhenOneIsRemoved() throws Exception {
        listedNow();
        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));
        assertThat(storedCollaborator()).isPresent();
        assertThat(readersListed()).as("after a grant").isFalse();

        listedNow();
        githubReportsCollaborator(null);
        handleIn(deliveryWorkspace, handler, loadPayload("member.removed"));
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
            Future<?> listing =
                    executor.submit(OrganizationJobs.capture(() -> transactionTemplate.executeWithoutResult(status -> {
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
                    })));
            Future<?> grant;
            try {
                assertThat(stamped.await(30, TimeUnit.SECONDS)).isTrue();
                GitHubMemberEventDTO added = loadPayload("member.added");
                grant = executor.submit(OrganizationJobs.capture(() -> handleIn(deliveryWorkspace, handler, added)));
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
                "UPDATE github.repository SET readers_listed_at = statement_timestamp() WHERE id = ?",
                testRepository.getId());
    }

    private boolean readersListed() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT readers_listed_at IS NOT NULL FROM github.repository WHERE id = ?",
                Boolean.class,
                testRepository.getId()));
    }

    @Test
    void shouldStoreAChangedPermissionWhenGitHubReportsTheChange() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));
        githubReportsCollaborator("maintain");

        handleIn(deliveryWorkspace, handler, loadPayload("member.edited"));

        assertThat(storedCollaborator())
                .get()
                .extracting(RepositoryCollaborator::getPermission)
                .isEqualTo(GHRepositoryPermission.MAINTAIN.name());
    }

    @Test
    void shouldRemoveTheCollaboratorWhenGitHubCannotBeReadForARemoval() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("member.added"));
        when(accessReader.collaboratorRole(anyLong(), anyString(), anyString(), anyLong()))
                .thenThrow(new IllegalStateException("GitHub unavailable"));

        handleIn(deliveryWorkspace, handler, loadPayload("member.removed"));

        assertThat(storedCollaborator()).isEmpty();
    }

    private Optional<RepositoryCollaborator> storedCollaborator() {
        Long userId = userRepository
                .findByNativeIdAndServerId(231_938_035L, gitServerId())
                .map(ProviderUser::getId)
                .orElse(null);
        return userId == null
                ? Optional.empty()
                : collaboratorRepository.findByRepositoryIdAndUserId(testRepository.getId(), userId);
    }

    private GitHubMemberEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubMemberEventDTO.class);
    }

    private Long gitServerId() {
        Long id = gitProvider.getId();
        assertNotNull(id);
        return id;
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
