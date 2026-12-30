package de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository.dto.GitLabPushEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitFileChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitObservation;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class GitLabPushEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private List<ProviderEventProof> deliveryProofs;

    @Autowired
    private GitLabPushEventHandler handler;

    @Autowired
    private GitLabPushCommits pushCommits;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ConnectionSettings connectionSettings;

    @Autowired
    private GitLabProjectAdmission admission;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private ProviderEventStore eventStore;

    @Autowired
    private JdbcTemplate eventJdbc;

    @Autowired
    private SharedEventRecorder events;

    private Workspace workspace;
    private Repository repository;

    @BeforeEach
    void setUpPush() {
        databaseTestUtils.cleanDatabase();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() ->
                        providers.save(new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));
        var organization = new Organization();
        organization.setNativeId(1L);
        organization.setLogin("hephaestustest");
        organization.setName("HephaestusTest");
        organization.setAvatarUrl("");
        organization.setHtmlUrl("https://gitlab.lrz.de/hephaestustest");
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization.setProviderId(Objects.requireNonNull(provider.getId()));
        organization = organizations.save(organization);

        var repository = new Repository();
        repository.setNativeId(246765L);
        repository.setName("demo-repository");
        repository.setNameWithOwner("hephaestustest/demo-repository");
        repository.setHtmlUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository.setOrganization(organization);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        Repository saved = repositories.save(repository);
        var workspace = new Workspace();
        workspace.setWorkspaceSlug("push-fixture");
        workspace.setDisplayName("Push fixture");
        workspace.resume();
        workspace.setAccountLogin("hephaestustest");
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaces.saveAndFlush(workspace);
        var connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(provider.getServerUrl(), 42L, null));
        ConnectionFixtures.confirmRoot(
                connection,
                new Connection.Root(42L, AccountType.ORG, Objects.requireNonNull(workspace.getAccountLogin()), null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspaceId(workspace.getId());
        WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(workspace.getId()));
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setNativeId(repository.getNativeId());
        monitors.saveAndFlush(monitor);

        this.workspace = workspace;
        this.repository = saved;
    }

    @Test
    void shouldProcessPushWhenExistingOrganizationIsLazyOutsidePreparationTransaction() throws Exception {
        Long repositoryId = repository.getId();
        GitLabPushEventDTO event;
        try (var input = new ClassPathResource("gitlab/push.json").getInputStream()) {
            event = objectMapper.readValue(input, GitLabPushEventDTO.class);
        }
        GitLabPushEventDTO push = event;
        new GitLabRouteTestFixtures.Deliveries(
                        connections,
                        connectionSettings,
                        admission,
                        objectMapper,
                        transactions,
                        "https://gitlab.lrz.de",
                        deliveryProofs)
                .handle(workspace, repository, push, () -> handle(handler, push));

        transactions.executeWithoutResult(status -> {
            var initial = commits.findByShaAndRepositoryId("9c5dedd52046bb5213189afc25f75e608a98d462", repositoryId)
                    .orElseThrow();
            assertThat(initial.getMessage()).isEqualTo("Initial commit");
            assertThat(initial.getChangedFiles()).isEqualTo(1);
            assertThat(initial.getAuthorEmail()).isEqualTo("max.muster@tum.de");
            assertThat(initial.getCommitterEmail()).isNull();
            assertThat(initial.getFileChanges()).singleElement().satisfies(change -> {
                assertThat(change.getFilename()).isEqualTo("README.md");
                assertThat(change.getChangeType()).isEqualTo(CommitFileChange.ChangeType.ADDED);
            });
        });
        assertThat(commits.findByShaAndRepositoryId("a4bf10d93a2d136f1db911b6f1c03d26d835a44f", repositoryId))
                .isPresent();
    }

    @Test
    void shouldAddNoFilesFromThePushAfterGitCapturedAnEmptyFileList() throws Exception {
        GitLabPushEventDTO push;
        try (var input = new ClassPathResource("gitlab/push.json").getInputStream()) {
            push = objectMapper.readValue(input, GitLabPushEventDTO.class);
        }
        var first = Objects.requireNonNull(push.commits()).getFirst();
        assertThat(first.added()).containsExactly("README.md");
        String sha = Objects.requireNonNull(first.id());
        long repositoryId = repository.getId();
        var actor = new CommitObservation.Actor(null, null);
        new CommitObservation(repositoryId, sha, "Captured", null, null, Instant.EPOCH, Instant.EPOCH, actor, actor)
                .storeProviderCommit(commits, 0, 0, 0);
        assertThat(eventJdbc.update(
                        "UPDATE git_commit SET git_details_captured_at=now() WHERE repository_id=? AND sha=?",
                        repositoryId,
                        sha))
                .isOne();

        new GitLabRouteTestFixtures.Deliveries(
                        connections,
                        connectionSettings,
                        admission,
                        objectMapper,
                        transactions,
                        "https://gitlab.lrz.de",
                        deliveryProofs)
                .handle(workspace, repository, push, () -> handle(handler, push));

        transactions.executeWithoutResult(status -> {
            var captured = commits.findByShaAndRepositoryId(sha, repositoryId).orElseThrow();
            assertThat(captured.getMessage()).isEqualTo("Captured");
            assertThat(captured.getChangedFiles()).isZero();
            assertThat(captured.getFileChanges()).isEmpty();
        });
        assertThat(commits.findByShaAndRepositoryId("a4bf10d93a2d136f1db911b6f1c03d26d835a44f", repositoryId))
                .isPresent();
    }

    /** A push names the files again after an erasure removed the author's message and file list (#6850). */
    @Test
    void shouldStoreNoFilesOrTextFromThePushOfACommitWhoseAuthorWasErased() throws Exception {
        GitLabPushEventDTO push;
        try (var input = new ClassPathResource("gitlab/push.json").getInputStream()) {
            push = objectMapper.readValue(input, GitLabPushEventDTO.class);
        }
        String sha = Objects.requireNonNull(
                Objects.requireNonNull(push.commits()).getFirst().id());
        long repositoryId = repository.getId();
        var actor = new CommitObservation.Actor(null, null);
        new CommitObservation(repositoryId, sha, "Stored", null, null, Instant.EPOCH, Instant.EPOCH, actor, actor)
                .storeProviderCommit(commits, 0, 0, 0);
        assertThat(eventJdbc.update(
                        "UPDATE git_commit SET author_erased=true WHERE repository_id=? AND sha=?", repositoryId, sha))
                .isOne();

        new GitLabRouteTestFixtures.Deliveries(
                        connections,
                        connectionSettings,
                        admission,
                        objectMapper,
                        transactions,
                        "https://gitlab.lrz.de",
                        deliveryProofs)
                .handle(workspace, repository, push, () -> handle(handler, push));

        transactions.executeWithoutResult(status -> {
            var erased = commits.findByShaAndRepositoryId(sha, repositoryId).orElseThrow();
            assertThat(erased.getMessage()).isEmpty();
            assertThat(erased.getAuthorEmail()).isNull();
            assertThat(erased.getFileChanges()).isEmpty();
        });
    }

    @Test
    void shouldRetryOnlyTheFailedCommitOfAPartiallyCommittedPush() throws Exception {
        GitLabPushEventDTO original;
        try (var input = new ClassPathResource("gitlab/push.json").getInputStream()) {
            original = objectMapper.readValue(input, GitLabPushEventDTO.class);
        }
        var push = original;
        var commitsInPush = Objects.requireNonNull(push.commits());
        assertThat(commitsInPush).hasSize(3);
        var first = commitsInPush.getFirst();
        String thirdSha = commitsInPush.get(2).id();
        String failedSha = commitsInPush.get(1).id();
        var failOnce = new AtomicBoolean(true);
        var delegate = delegatesTo(commits);
        var interrupted = mock(CommitRepository.class, call -> {
            if (call.getMethod().getName().equals("upsertPushedCommit")
                    && failedSha.equals(call.<CommitObservation>getArgument(0).sha())
                    && failOnce.getAndSet(false)) {
                throw new IllegalStateException("The second commit transaction failed");
            }
            return delegate.answer(call);
        });
        var deliveries = new GitLabRouteTestFixtures.Deliveries(
                connections,
                connectionSettings,
                admission,
                objectMapper,
                transactions,
                "https://gitlab.lrz.de",
                deliveryProofs);
        long delivery =
                StoredEventHandling.leased(eventStore, eventJdbc, workspace.getId(), "gitlab.?connection.1.push");
        Workspace target = workspace;
        Repository project = repository;
        Consumer<EventSteps> handling = attempt ->
                deliveries.handle(target, project, push, () -> TestEventAttempt.handle(handler, push, attempt));
        ReflectionTestUtils.setField(pushCommits, "commitRepository", interrupted);
        try {
            assertThatThrownBy(() -> StoredEventHandling.dispatch(inbox, delivery, 1, Instant.now(), handling))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(commits.findByShaAndRepositoryId(first.id(), repository.getId()))
                    .isPresent();
            assertThat(commits.findByShaAndRepositoryId(failedSha, repository.getId()))
                    .isEmpty();
            assertThat(commits.findByShaAndRepositoryId(thirdSha, repository.getId()))
                    .isPresent();
            StoredEventHandling.dispatch(inbox, delivery, 1, Instant.now(), handling);
            for (var commit : commitsInPush) {
                assertThat(commits.findByShaAndRepositoryId(commit.id(), repository.getId()))
                        .isPresent();
            }
            assertThat(events.stream(
                                    ScmDomainEvent.CommitCreated.class,
                                    event -> event.commit().repositoryId(),
                                    repository.getId())
                            .map(event -> event.commit().sha())
                            .toList())
                    .containsExactlyInAnyOrder(first.id(), failedSha, thirdSha);
        } finally {
            ReflectionTestUtils.setField(pushCommits, "commitRepository", commits);
        }
    }
}
