package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitFileChange;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.dto.GitLabPushEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitLabPushEventHandlerIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return workspace.getId();
    }

    @Autowired
    private List<ProviderEventProof> deliveryProofs;

    @Autowired
    private GitLabPushEventHandler handler;

    @Autowired
    private GitLabPushCommits pushCommits;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private GroupRepository groups;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedProjectRepository connectedProjects;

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
    @FixtureSql.Rows
    private JdbcTemplate eventJdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private SharedEventRecorder events;

    private Workspace workspace;
    private Project project;

    @BeforeEach
    void setUpPush() {
        databaseTestUtils.cleanDatabase();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() ->
                        providers.save(new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));
        long serverId = Objects.requireNonNull(provider.getId());
        var group = new Group();
        group.setNativeId(1L);
        group.setServerId(serverId);
        group.setFullPath("hephaestustest");
        group.setName("HephaestusTest");
        group.setWebUrl("https://gitlab.lrz.de/hephaestustest");

        var project = new Project();
        project.setNativeId(246765L);
        project.setServerId(serverId);
        project.setName("demo-repository");
        project.setPathWithNamespace("hephaestustest/demo-repository");
        project.setWebUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        project.setVisibility(ProjectVisibility.PRIVATE);
        project.setDefaultBranch("main");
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
        group.setWorkspaceId(workspace.getId());
        group.setConnectionId(
                Objects.requireNonNull(connections.saveAndFlush(connection).getId()));
        this.workspace = workspace;
        this.project = OrganizationJobs.workspace(workspace.getId()).call(() -> {
            project.setGroup(groups.save(group));
            var saved = projects.save(project);
            connectedProjects.saveAndFlush(ConnectedProjectFixtures.connected(this.workspace.getId(), saved));
            return saved;
        });
    }

    @Test
    void shouldProcessPushWhenTheStoredGroupIsLazyOutsideThePreparationTransaction() throws Exception {
        Long repositoryId = project.getId();
        GitLabPushEventDTO event;
        try (var input = new ClassPathResource("integrations/gitlab/push.json").getInputStream()) {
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
                .handle(workspace, project, push, () -> handle(handler, push));

        transactions.executeWithoutResult(status -> {
            var initial = commits.findByShaAndRepositoryId("9c5dedd52046bb5213189afc25f75e608a98d462", repositoryId)
                    .orElseThrow();
            assertThat(initial.getMessage()).isEqualTo("Initial commit");
            assertThat(initial.getChangedFiles()).isEqualTo(1);
            assertThat(addressOf(initial.getId(), "AUTHOR")).isEqualTo("max.muster@tum.de");
            assertThat(addressOf(initial.getId(), "COMMITTER")).isNull();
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
        try (var input = new ClassPathResource("integrations/gitlab/push.json").getInputStream()) {
            push = objectMapper.readValue(input, GitLabPushEventDTO.class);
        }
        var first = Objects.requireNonNull(push.commits()).getFirst();
        assertThat(first.added()).containsExactly("README.md");
        String sha = Objects.requireNonNull(first.id());
        long repositoryId = project.getId();
        var actor = new CommitObservation.Actor(null, null);
        new CommitObservation(repositoryId, sha, "Captured", null, Instant.EPOCH, Instant.EPOCH, actor, actor)
                .storeProviderCommit(commits, 0, 0, 0);
        assertThat(fixtureRows.update(
                        "UPDATE git.commit SET git_details_captured_at=now() WHERE repository_id=? AND sha=?",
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
                .handle(workspace, project, push, () -> handle(handler, push));

        transactions.executeWithoutResult(status -> {
            var captured = commits.findByShaAndRepositoryId(sha, repositoryId).orElseThrow();
            assertThat(captured.getMessage()).isEqualTo("Captured");
            assertThat(captured.getChangedFiles()).isZero();
            assertThat(captured.getFileChanges()).isEmpty();
        });
        assertThat(commits.findByShaAndRepositoryId("a4bf10d93a2d136f1db911b6f1c03d26d835a44f", repositoryId))
                .isPresent();
    }

    @Test
    void shouldKeepTheAuthorAndCoAuthorErasedOnANewPush(@Autowired ErasedAddresses addresses) throws Exception {
        long server = Objects.requireNonNull(project.getServerId());
        addresses.keep(server, "author@example.org");
        addresses.keep(server, "coauthor@example.org");
        var payload =
                objectMapper.readTree(new ClassPathResource("integrations/gitlab/push.json").getContentAsByteArray());
        var commit = (ObjectNode) payload.path("commits").path(0);
        ((ObjectNode) commit.path("author")).put("name", "Gone").put("email", "Author@example.org");
        commit.put("message", "Work\n\nCo-authored-by: Gone <Coauthor@example.org>");
        var push = objectMapper.treeToValue(payload, GitLabPushEventDTO.class);

        new GitLabRouteTestFixtures.Deliveries(
                        connections,
                        connectionSettings,
                        admission,
                        objectMapper,
                        transactions,
                        "https://gitlab.lrz.de",
                        deliveryProofs)
                .handle(workspace, project, push, () -> handle(handler, push));

        assertThat(fixtureRows.queryForList(
                        """
                SELECT ca.role FROM git.commit c JOIN git.commit_actor ca ON ca.commit_id=c.id
                JOIN git.actor a ON a.id=ca.actor_id
                WHERE c.repository_id=? AND c.sha=? AND c.text_erased AND c.message='' AND c.message_body IS NULL
                  AND a.erased AND a.name IS NULL AND a.email IS NULL
                """, String.class, project.getId(), commit.path("id").asString()))
                .containsExactlyInAnyOrder("AUTHOR", "CO_AUTHOR");
    }

    /** A push names the files again after an erasure removed the author's message and file list (#6850). */
    @Test
    void shouldStoreNoFilesOrTextFromThePushOfACommitWhoseAuthorWasErased() throws Exception {
        GitLabPushEventDTO push;
        try (var input = new ClassPathResource("integrations/gitlab/push.json").getInputStream()) {
            push = objectMapper.readValue(input, GitLabPushEventDTO.class);
        }
        String sha = Objects.requireNonNull(
                Objects.requireNonNull(push.commits()).getFirst().id());
        long repositoryId = project.getId();
        var actor = new CommitObservation.Actor(null, null);
        new CommitObservation(repositoryId, sha, "Stored", null, Instant.EPOCH, Instant.EPOCH, actor, actor)
                .storeProviderCommit(commits, 0, 0, 0);
        assertThat(fixtureRows.update(
                        "UPDATE git.actor SET erased=true,name=NULL,email=NULL WHERE id IN (SELECT ca.actor_id FROM git.commit_actor ca JOIN git.commit c ON c.id=ca.commit_id WHERE c.repository_id=? AND c.sha=? AND ca.role='AUTHOR')",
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
                .handle(workspace, project, push, () -> handle(handler, push));

        transactions.executeWithoutResult(status -> {
            var erased = commits.findByShaAndRepositoryId(sha, repositoryId).orElseThrow();
            assertThat(erased.getMessage()).isEmpty();
            assertThat(addressOf(erased.getId(), "AUTHOR")).isNull();
            assertThat(erased.getFileChanges()).isEmpty();
        });
    }

    @Test
    void shouldRetryOnlyTheFailedCommitOfAPartiallyCommittedPush() throws Exception {
        GitLabPushEventDTO original;
        try (var input = new ClassPathResource("integrations/gitlab/push.json").getInputStream()) {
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
        Project pushedTo = project;
        Consumer<EventSteps> handling = attempt ->
                deliveries.handle(target, pushedTo, push, () -> TestEventAttempt.handle(handler, push, attempt));
        ReflectionTestUtils.setField(pushCommits, "commitRepository", interrupted);
        try {
            assertThatThrownBy(() -> StoredEventHandling.dispatch(inbox, delivery, 1, Instant.now(), handling))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(commits.findByShaAndRepositoryId(first.id(), project.getId()))
                    .isPresent();
            assertThat(commits.findByShaAndRepositoryId(failedSha, project.getId()))
                    .isEmpty();
            assertThat(commits.findByShaAndRepositoryId(thirdSha, project.getId()))
                    .isPresent();
            StoredEventHandling.dispatch(inbox, delivery, 1, Instant.now(), handling);
            for (var commit : commitsInPush) {
                assertThat(commits.findByShaAndRepositoryId(commit.id(), project.getId()))
                        .isPresent();
            }
            assertThat(events.stream(
                                    ScmDomainEvent.CommitCreated.class,
                                    event -> event.commit().repositoryId(),
                                    project.getId())
                            .map(event -> event.commit().sha())
                            .toList())
                    .containsExactlyInAnyOrder(first.id(), failedSha, thirdSha);
        } finally {
            ReflectionTestUtils.setField(pushCommits, "commitRepository", commits);
        }
    }

    private @Nullable String addressOf(long commit, String role) {
        return fixtureRows.queryForObject("""
                SELECT NULLIF(a.email, '') FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id
                WHERE ca.commit_id=? AND ca.role=?
                """, String.class, commit, role);
    }
}
