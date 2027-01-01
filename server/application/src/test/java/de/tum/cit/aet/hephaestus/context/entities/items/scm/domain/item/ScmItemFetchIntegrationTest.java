package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import static de.tum.cit.aet.hephaestus.context.integrations.git.access.GitCredentialFixtures.signIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.IssueMentions;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.GitOperationException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider.SyncContext;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitAddressRules;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitContributorQuery;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitRangeAuthors;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitCredentials;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager.CommitSignature;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionWriter;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.backfill.GitLabHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.eclipse.jgit.api.errors.InvalidRemoteException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * The item source runs against the real database and its transactions. Only the provider is replaced: the credential
 * mint and the fetch record whether a transaction was active when they were called.
 */
class ScmItemFetchIntegrationTest extends BaseIntegrationTest {
    private static final String URL = "https://gitlab.example.test";

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityProviderLookup providerLookup;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ActiveConnections sourceConnections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private MergeRequestRepository pulls;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private ScmItemAccess items;

    @Autowired
    private GitLabSyncProperties properties;

    @Autowired
    private GitLabProjectAdmission admission;

    @Autowired
    private ApplicationContext context;

    private final GitLabGraphQlClientProvider clients = mock(GitLabGraphQlClientProvider.class);

    @Autowired
    private IssueEvidenceVersion issueVersions;

    @Autowired
    private GitContributorQuery contributorQueries;

    @Autowired
    private CommitAuthorResolver authorResolver;

    @Autowired
    private List<CommitAddressRules> addressRules;

    @Autowired
    private GitLabIssueRepository issues;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private NoteRepository notes;

    private final SimpleMeterRegistry discussionMeters = new SimpleMeterRegistry();

    @Autowired
    private ScmCaptureConsent consent;

    @Autowired
    private ScmRetainedOccasionEvidence occasionEvidence;

    @Autowired
    private ScmItemTransactions itemTransactions;

    @Autowired
    private PlatformTransactionManager transactions;

    private final GitRepositoryManager git = mock(GitRepositoryManager.class);
    private final GitCredentials credentials = mock(GitCredentials.class);

    /** Whether a transaction was active at each credential mint and each fetch, in order. */
    private final List<Boolean> transactionAtProvider = new CopyOnWriteArrayList<>();

    private ScmItemService sources;
    private ScmReviewHold hold;

    @BeforeEach
    void setUp() {
        when(git.isEnabled()).thenReturn(true);
        when(credentials.find(anyLong(), anyLong(), eq(IntegrationKind.GITLAB), startsWith(URL + "/")))
                .thenAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return Optional.of(signIn("token"));
                });
        doAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return null;
                })
                .when(git)
                .ensureRepository(any(), anyString(), any());
        when(git.reviewBase(any(), anyString(), anyString())).thenAnswer(call -> call.getArgument(1));
        var built = pipeline(git);
        sources = built.sources();
        hold = built.hold();
    }

    private record Pipeline(ScmItemService sources, ScmReviewHold hold) {}

    private Pipeline pipeline(GitRepositoryManager git) {
        var stored = context.getBean(StoredWorkReader.class);
        var access = new ScmRepositoryAccess(sourceConnections, stored, providerLookup);
        var preparer = new GitReviewRepository(git, stored, sourceConnections, credentials, providerLookup);
        // Built on the provider double, so that both read this test's mirror rather than a disabled one.
        var linked = new LinkedWorkItemContentSource(preparer);
        var workLookup = new ScmWorkLookup(stored, items, List.of(discussionReader()), discussionMeters);
        var rangeAuthors = new GitRangeAuthors(git, contributorQueries, authorResolver, providerLookup, addressRules);
        var capture = new ScmWorkCapture(
                linked,
                new ScmCaptureContributors(users, consent, rangeAuthors),
                preparer,
                workLookup,
                items,
                occasionEvidence);
        var service = new ScmItemService(
                items,
                access,
                workLookup,
                issueVersions,
                capture,
                occasionEvidence,
                itemTransactions,
                Clock.systemUTC());
        return new Pipeline(service, new ScmReviewHold(capture, preparer, rangeAuthors, itemTransactions));
    }

    private GitLabDiscussionReader discussionReader() {
        var writer = context.getBean(GitLabDiscussionWriter.class);
        var discussions = new GitLabDiscussionSyncService(
                clients, context.getBean(GitLabGraphQlResponseHandler.class), writer, properties, admission, pulls);
        return new GitLabDiscussionReader(clients, properties, admission, discussions, writer, issues, pulls);
    }

    private int write(Supplier<Integer> write) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> write.get()));
    }

    private ItemSnapshot pin(ItemRef item) {
        return OrganizationJobs.workspace(item.workspaceId()).call(() -> sources.pin(item, null));
    }

    private ConnectionFencingToken grant(ItemRef item) {
        return sourceConnections
                .findActive(item.workspaceId(), Objects.requireNonNull(item.connectionId()))
                .orElseThrow()
                .fencingToken();
    }

    private void answer(
            ItemRef item, String document, Function<ScriptedGraphQlClient.Request, Mono<ClientGraphQlResponse>> reply) {
        var grant = grant(item);
        when(clients.forConnection(eq(item.workspaceId()), eq(grant), any()))
                .thenReturn(ScriptedGraphQlClient.of(request -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    assertThat(request.document()).isEqualTo(document);
                    return reply.apply(request);
                }));
    }

    private String gitLabParentId(ItemRef item) {
        long id = StoredWorkFixtures.mirrorId(item);
        boolean change = item.kind().equals(ScmItemEvents.MERGE_REQUEST);
        GitLabWork parent =
                change ? pulls.findById(id).orElseThrow() : issues.findById(id).orElseThrow();
        return "gid://gitlab/" + (change ? "MergeRequest/" : "Issue/") + parent.getNativeId();
    }

    private ItemRef issueItem(Fixture fixture) {
        var root = repositoryItem(fixture);
        var issue = new GitLabIssue();
        issue.setServerId(fixture.project().getServerId());
        issue.setProject(fixture.project());
        issue.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        issue.setIid(9);
        issue.setTitle("Document the change");
        issue.setState(GitLabIssue.State.OPENED);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        issue.setWebUrl(fixture.project().getWebUrl() + "/-/issues/9");
        long id = issues.saveAndFlush(issue).getId();
        return StoredWorkFixtures.selectWork(root.workspaceId(), root.itemId(), id);
    }

    @Test
    void shouldAskGitLabForTheCommentsOfAnIssueOnceBeforeAReviewReadsThem() {
        var item = issueItem(fixture());
        var page = Map.of("count", 0, "nodes", List.of(), "pageInfo", Map.of("hasNextPage", false));
        answer(
                item,
                "GetIssueNotes",
                call -> Mono.just(GraphQlResponses.of(
                        Map.of("project", Map.of("issue", Map.of("id", gitLabParentId(item), "notes", page))),
                        List.of())));
        var pinned = pin(item);

        assertThat(OrganizationJobs.workspace(item.workspaceId()).call(() -> sources.fetchMissing(pinned)))
                .isTrue();

        assertThat(issues.findById(StoredWorkFixtures.mirrorId(item))
                        .orElseThrow()
                        .getDiscussionsUnstoredNotes())
                .isEqualTo(UnstoredNotes.NONE);
        assertThat(OrganizationJobs.workspace(item.workspaceId()).call(() -> sources.fetchMissing(pinned)))
                .isFalse();
        assertThat(transactionAtProvider).containsExactly(false);
    }

    /**
     * The other reads here get a Java number for the count. This one goes through the client of the application, whose
     * mapper decides which Java type the reader sees.
     */
    @Test
    void shouldReadTheNotesOfAGitLabIssueWholeFromTheAnswersThatGitLabSends() throws Exception {
        var fixture = fixture();
        var item = issueItem(fixture);
        var issue = issues.findById(StoredWorkFixtures.mirrorId(item)).orElseThrow();
        long issueId = Objects.requireNonNull(issue.getId());
        long authorId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var target = new ScmDiscussionSource.Target(
                issueId,
                issue.getIid(),
                false,
                fixture.project().getPathWithNamespace(),
                Objects.requireNonNull(fixture.project().getId()));
        try (var gitLab = new MockWebServer()) {
            gitLab.start();
            for (boolean more : new boolean[] {true, false})
                gitLab.enqueue(new MockResponse.Builder()
                        .addHeader("Content-Type", "application/json")
                        .body("""
                        {"data":{"project":{"issue":{"id":"%1$s","notes":{
                          "count":2,"pageInfo":{"hasNextPage":%4$b,"endCursor":"cursor-%4$b"},
                          "nodes":[{"id":"gid://gitlab/Note/%2$d","body":"An issue note","system":false,
                            "internal":false,"url":"https://gitlab.example.test/note/%2$d",
                            "author":{"id":"gid://gitlab/User/%3$d","username":"author-%3$d","name":"Author",
                              "avatarUrl":null,"webUrl":"https://gitlab.example.test/author-%3$d",
                              "publicEmail":"","bot":false},
                            "createdAt":"2025-01-03T10:00:00Z","updatedAt":"2025-01-03T10:00:00Z"}]}}}}}
                        """.formatted(
                                        gitLabParentId(item),
                                        ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                                        authorId,
                                        more))
                        .build());
            var grant = grant(item);
            var stored = new ConnectedWorkspaces();
            var source =
                    ActiveConnectionFixtures.gitLab(grant.connectionId(), 42L, "http://127.0.0.1:" + gitLab.getPort());
            stored.connect(item.workspaceId(), ActiveConnectionFixtures.withGrant(source, grant), "synthetic-token");
            var application = new GitLabGraphQlClientProvider(
                    GitLabCallsFixture.over(stored, () -> context.getBean(WebClient.Builder.class)));
            when(clients.forConnection(eq(item.workspaceId()), eq(grant), any()))
                    .thenAnswer(call ->
                            application.forConnection(item.workspaceId(), grant, call.<Duration>getArgument(2)));

            assertThat(OrganizationJobs.workspace(item.workspaceId())
                            .call(() -> discussionReader()
                                    .read(item.workspaceId(), Objects.requireNonNull(item.connectionId()), target))
                            .outcome())
                    .isEqualTo(ScmDiscussionSource.Outcome.WHOLE);
            assertThat(gitLab.getRequestCount()).isEqualTo(2);
            assertThat(Objects.requireNonNull(gitLab.takeRequest().getBody()).utf8())
                    .doesNotContain("cursor-true");
            assertThat(Objects.requireNonNull(gitLab.takeRequest().getBody()).utf8())
                    .contains("\"after\":\"cursor-true\"");
        }

        assertThat(notes.countByIssue_Id(issueId)).isEqualTo(2);
        assertThat(issues.findById(issueId).orElseThrow().getUserNotesCount()).isEqualTo(2);
    }

    /**
     * The sync holds the issue and has not yet written its author, who also wrote the note. A reader that held the
     * author's row while it waits for the issue would deadlock with the sync.
     */
    @Test
    void shouldStoreTheNotesOfAGitLabIssueWhileASyncWritesTheirAuthor() {
        var fixture = fixture();
        var item = issueItem(fixture);
        var issue = issues.findById(StoredWorkFixtures.mirrorId(item)).orElseThrow();
        long issueId = Objects.requireNonNull(issue.getId());
        long repositoryId = Objects.requireNonNull(fixture.project().getId());
        long authorId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        String login = "author-" + authorId;
        var note = Map.of(
                "id",
                "gid://gitlab/Note/" + ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "body",
                "An issue note",
                "internal",
                false,
                "system",
                false,
                "author",
                Map.of("id", "gid://gitlab/User/" + authorId, "username", login, "name", "Author"));
        var page = Map.of("count", 1, "nodes", List.of(note), "pageInfo", Map.of("hasNextPage", false));
        answer(
                item,
                "GetIssueNotes",
                call -> Mono.just(GraphQlResponses.of(
                        Map.of("project", Map.of("issue", Map.of("id", gitLabParentId(item), "notes", page))),
                        List.of())));
        var target = new ScmDiscussionSource.Target(
                issueId, issue.getIid(), false, fixture.project().getPathWithNamespace(), repositoryId);
        var issueSync = context.getBean(GitLabIssueProcessor.class);
        var synced = new GitLabIssueProcessor.SyncIssueData(
                gitLabParentId(item),
                String.valueOf(issue.getIid()),
                "Document the change again",
                null,
                "opened",
                false,
                issue.getWebUrl(),
                Instant.now().toString(),
                Instant.now().plusSeconds(1).toString(),
                null,
                "gid://gitlab/User/" + authorId,
                login,
                "Author",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);

        var check = meetings.meet(
                Tx.stopping(
                        () -> OrganizationJobs.workspace(item.workspaceId())
                                .call(() -> issueSync.processFromSync(
                                        synced, ProcessingContext.forSync(item.workspaceId(), fixture.project()))),
                        "for no key update"),
                Tx.running(() -> OrganizationJobs.workspace(item.workspaceId())
                        .call(() -> discussionReader()
                                .read(item.workspaceId(), Objects.requireNonNull(item.connectionId()), target))));

        assertThat(check.secondWaited()).as("the reader waits for the issue").isTrue();
        assertThat(check.second().outcome()).isEqualTo(ScmDiscussionSource.Outcome.WHOLE);
        assertThat(notes.countByIssue_Id(issueId)).isOne();
        var stored = issues.findById(issueId).orElseThrow();
        assertThat(stored.getTitle()).isEqualTo("Document the change again");
        assertThat(stored.getUserNotesCount()).isOne();
    }

    @Test
    void shouldReadNoDiscussionForAnotherWorkspaceOnTheSameProvider() {
        var owner = fixture();
        var other = fixture();
        long issueId = StoredWorkFixtures.mirrorId(issueItem(owner));
        long pullId = StoredWorkFixtures.mirrorId(pullRequestItem(owner));
        var project = owner.project();
        var issue = new ScmDiscussionSource.Target(issueId, 9, false, project.getPathWithNamespace(), project.getId());
        var pull = new ScmDiscussionSource.Target(pullId, 7, true, project.getPathWithNamespace(), project.getId());

        for (var target : List.of(issue, pull))
            for (long connection : List.of(other.connectionId(), owner.connectionId()))
                assertThat(OrganizationJobs.workspace(other.workspaceId())
                                .call(() -> discussionReader().read(other.workspaceId(), connection, target))
                                .outcome())
                        .isEqualTo(ScmDiscussionSource.Outcome.NOT_ADMITTED);

        verifyNoInteractions(clients);
        var storedIssue = issues.findById(issueId).orElseThrow();
        assertThat(storedIssue.getUserNotesCount()).isNull();
        assertThat(storedIssue.getDiscussionsUnstoredNotes()).isNull();
        var storedPull = pulls.findById(pullId).orElseThrow();
        assertThat(storedPull.getDiscussionsReadWhole()).isNull();
        assertThat(storedPull.getDiscussionsUnstoredNotes()).isNull();
    }

    @Test
    void shouldClearAGapOnlyWithAWholeReadThatSawIt() {
        var owner = fixture();
        long issueId = StoredWorkFixtures.mirrorId(issueItem(owner));
        long pullId = StoredWorkFixtures.mirrorId(pullRequestItem(owner));
        assertThat(write(() -> issues.recordUnstoredNote(issueId, UnstoredNotes.INTERNAL)))
                .isOne();
        assertThat(write(() -> pulls.recordUnstoredNote(pullId, UnstoredNotes.INTERNAL)))
                .isOne();

        assertThat(write(() -> pulls.recordDiscussions(pullId, false, null, UnstoredNotes.INTERNAL)))
                .isOne();
        // A whole read that saw no gap must not clear one that a webhook recorded while it read.
        assertThat(write(() -> pulls.recordDiscussions(pullId, true, UnstoredNotes.NONE, UnstoredNotes.NONE)))
                .isZero();
        assertThat(write(() -> issues.recordDiscussions(issueId, null, 0, UnstoredNotes.NONE, null)))
                .isZero();
        assertThat(gaps(issueId, pullId)).containsOnly(UnstoredNotes.INTERNAL);

        assertThat(write(() -> pulls.recordDiscussions(pullId, true, UnstoredNotes.NONE, UnstoredNotes.INTERNAL)))
                .isOne();
        assertThat(write(() -> issues.recordDiscussions(issueId, null, 0, UnstoredNotes.NONE, UnstoredNotes.INTERNAL)))
                .isOne();
        assertThat(gaps(issueId, pullId)).containsOnly(UnstoredNotes.NONE);

        // A partial read never downgrades a refusal, whatever it finds.
        assertThat(write(() -> pulls.recordDiscussions(pullId, true, UnstoredNotes.REFUSED, UnstoredNotes.NONE)))
                .isOne();
        assertThat(write(() -> pulls.recordDiscussions(pullId, false, UnstoredNotes.INTERNAL, UnstoredNotes.REFUSED)))
                .isOne();
        assertThat(write(() -> pulls.recordDiscussions(pullId, false, null, UnstoredNotes.REFUSED)))
                .isOne();
        assertThat(pulls.findById(pullId).orElseThrow().getDiscussionsUnstoredNotes())
                .isEqualTo(UnstoredNotes.REFUSED);
    }

    private List<UnstoredNotes> gaps(long issueId, long pullId) {
        return List.of(
                Objects.requireNonNull(issues.findById(issueId).orElseThrow().getDiscussionsUnstoredNotes()),
                Objects.requireNonNull(pulls.findById(pullId).orElseThrow().getDiscussionsUnstoredNotes()));
    }

    @ParameterizedTest
    @CsvSource({"true, INTERNAL_NOTE", "false, INTERNAL_NOTE", "true, NOTE_NOT_STORED", "false, NOTE_NOT_STORED"})
    void shouldStopRepairAfterOneFullReadEvenWhenAnUnstoredNoteLimitsCapture(boolean mergeRequest, String reason) {
        var fixture = fixture();
        OrganizationJobs.workspace(fixture.workspaceId()).run(() -> assertRepairStops(fixture, mergeRequest, reason));
    }

    private void assertRepairStops(Fixture fixture, boolean mergeRequest, String reason) {
        long workspaceId = fixture.workspaceId();
        var repository = fixture.project();
        String path = repository.getPathWithNamespace();
        var item = mergeRequest ? pullRequestItem(fixture) : issueItem(fixture);
        var project = admission.capture(workspaceId, repository).orElseThrow();
        var target = SyncTargetTestBuilder.syncTarget()
                .nativeId(repository.getNativeId())
                .id(project.monitorId())
                .scopeId(workspaceId)
                .repositoryNameWithOwner(path)
                .pullRequestBackfillHighWaterMark(7)
                .pullRequestBackfillCheckpoint(0)
                .build();
        var targets = mock(SyncTargetProvider.class);
        var repositorySources = mock(RepositorySources.class);
        var mergeRequests = mock(GitLabMergeRequestSyncService.class);
        var handle = mock(SyncExecutionHandle.class);
        var repair = new GitLabHistoricalBackfillService(
                targets,
                projects,
                repositorySources,
                null,
                mergeRequests,
                new SyncSchedulerProperties(7, "0 0 3 * * *", 15, null, null),
                pulls,
                issues,
                admission);
        int total = mergeRequest ? 1 : 0;
        when(repositorySources.serverId(workspaceId, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(project.connection().serverId()));
        when(mergeRequests.countMergeRequests(workspaceId, path)).thenReturn(total);
        when(targets.getSyncSession(workspaceId, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(new SyncSession(
                        workspaceId,
                        "group",
                        "Group",
                        "group",
                        null,
                        URL,
                        List.of(target),
                        new SyncContext(workspaceId, "group", "Group", null),
                        project.connection().connectionId())));
        when(targets.restartCompletedBackfill(workspaceId, target.id(), total, total, true))
                .thenReturn(Optional.of(target));
        repair.repairCompletedRepositories(workspaceId, handle);
        verify(targets).restartCompletedBackfill(workspaceId, target.id(), total, total, true);

        var end = Map.of("hasNextPage", false);
        var hidden = Map.of("id", "gid://gitlab/Note/1", "internal", true, "system", false);
        var refused = Map.of("body", "Missing id", "internal", false, "system", false);
        var nodes = reason.equals("INTERNAL_NOTE") ? List.of(hidden) : List.of(hidden, refused);
        var page = Map.of("count", nodes.size(), "nodes", nodes, "pageInfo", end);
        var discussion = Map.of("id", "gid://gitlab/Discussion/1", "notes", page);
        var projectData = mergeRequest
                ? Map.of(
                        "mergeRequest",
                        Map.of(
                                "id",
                                gitLabParentId(item),
                                "discussions",
                                Map.of("nodes", List.of(discussion), "pageInfo", end)))
                : Map.of("issue", Map.of("id", gitLabParentId(item), "notes", page));
        answer(
                item,
                mergeRequest ? "GetMergeRequestDiscussions" : "GetIssueNotes",
                call -> Mono.just(GraphQlResponses.of(Map.of("project", projectData), List.of())));
        if (mergeRequest) mirrorHolds(true);
        sources.fetchMissing(pin(item));
        assertThat(transactionAtProvider).containsExactly(false);

        repair.repairCompletedRepositories(workspaceId, handle);
        verify(mergeRequests, times(2)).countMergeRequests(workspaceId, path);
        verify(targets).restartCompletedBackfill(workspaceId, target.id(), total, total, true);
        verify(handle, never()).reportWarnings();
    }

    @Test
    void shouldHoldAPullRequestWithoutAFetchWhileACommitOfTheHeldRangeNamesSomebodyUnknown() {
        mirrorHolds(true);
        String address = UUID.randomUUID() + "@example.com";
        var pullRef = pullRequestItem(fixture());
        commitsNameTheirAuthor(address);
        var pinned = pin(pullRef);

        assertThat(hold.hold(pinned, null)).contains(ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN);

        // Exactly the pinned base and head.
        verify(git).forEachCommitSignature(any(), eq("b".repeat(40)), eq("a".repeat(40)), any());
        assertThat(transactionAtProvider).isEmpty();

        var author = author(pullRef);
        author.setEmail(address);
        users.saveAndFlush(author);

        assertThat(hold.hold(pinned, null)).isEmpty();
    }

    @Test
    void shouldFetchTheRangeOnceOutsideATransactionWhenTheMirrorDoesNotHoldIt() {
        mirrorHolds(false);
        doAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    mirrorHolds(true);
                    return null;
                })
                .when(git)
                .ensureRepository(any(), anyString(), any());
        commitsNameTheirAuthor(UUID.randomUUID() + "@example.com");
        var pinned = pin(pullRequestItem(fixture()));

        assertThat(hold.hold(pinned, null)).contains(ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN);
        assertThat(hold.hold(pinned, null)).contains(ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN);

        // One credential mint and one fetch for both requests.
        assertThat(transactionAtProvider).containsExactly(false, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"fetch fails", "fetch brings no commit", "no credential", "commit unreadable"})
    void shouldSayThatTheCommitsCannotBeReadAndLogNoAddress(String cause) {
        mirrorHolds(cause.equals("commit unreadable"));
        switch (cause) {
            case "fetch fails" ->
                doThrow(new RepositoryFetchException(new InvalidRemoteException("ada@example.com"), false))
                        .when(git)
                        .ensureRepository(any(), anyString(), any());
            case "no credential" ->
                doReturn(Optional.empty())
                        .when(credentials)
                        .find(anyLong(), anyLong(), eq(IntegrationKind.GITLAB), anyString());
            case "commit unreadable" ->
                doThrow(new GitOperationException("Cannot read", new IllegalStateException("ada@example.com")))
                        .when(git)
                        .forEachCommitSignature(any(), anyString(), anyString(), any());
            default -> {}
        }
        var pinned = pin(pullRequestItem(fixture()));

        try (var logs = new LogCapture(ScmReviewHold.class)) {
            assertThat(hold.hold(pinned, null)).contains(ReviewRequestReason.COMMITS_UNREADABLE);

            assertThat(logs.messagesAtLeast(Level.WARN))
                    .singleElement()
                    .asString()
                    .contains("workspaceId=" + pinned.item().workspaceId())
                    .doesNotContain("ada@example.com");
        }
    }

    @Test
    void shouldHoldNothingWhenTheServerReadsNoClone() {
        when(git.isEnabled()).thenReturn(false);

        assertThat(hold.hold(pin(pullRequestItem(fixture())), null)).isEmpty();

        verify(git, never()).forEachCommitSignature(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldHoldNoIssue() {
        assertThat(hold.hold(pin(issueItem(fixture())), null)).isEmpty();

        verify(git, never()).forEachCommitSignature(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldReadTheCommitsAndTheNamedIssuesOfAMergeRequest() {
        var fixture = fixture();
        OrganizationJobs.workspace(fixture.workspaceId()).run(() -> assertCommitAndIssueReads(fixture));
    }

    private void assertCommitAndIssueReads(Fixture fixture) {
        mirrorHolds(true);
        sources = pipeline(git).sources();
        String address = UUID.randomUUID() + "@example.com";
        var pullRef = pullRequestItem(fixture);
        var author = author(pullRef);
        author.setEmail(address);
        users.saveAndFlush(author);
        jdbc.update(
                "UPDATE gitlab.merge_request SET description=? WHERE id=?",
                "See #7 and #9",
                StoredWorkFixtures.mirrorId(pullRef));
        long issue = StoredWorkFixtures.mirrorId(issueItem(fixture));
        doAnswer(call -> {
                    call.<Consumer<CommitSignature>>getArgument(3)
                            .accept(new CommitSignature("a".repeat(40), address, address, "Fixes #11"));
                    return null;
                })
                .when(git)
                .forEachCommitSignature(any(), anyString(), anyString(), any());
        doAnswer(call -> {
                    call.<Consumer<CommitDetails>>getArgument(3)
                            .accept(new CommitDetails(
                                    "a".repeat(40),
                                    "Fixes #11",
                                    null,
                                    "Ada",
                                    address,
                                    Instant.EPOCH,
                                    "Ada",
                                    address,
                                    Instant.EPOCH,
                                    0,
                                    0,
                                    0,
                                    List.of(),
                                    List.of("b".repeat(40)),
                                    "Fixes #11"));
                    return null;
                })
                .when(git)
                .forEachCommitBetween(any(), anyString(), anyString(), any());
        var pinned = pin(pullRef);

        var mentions = sources.issueMentions(pinned, true).orElseThrow();
        assertThat(mentions.commits()).isTrue();
        assertThat(mentions.numbers()).containsExactly(7, 9, 11);
        assertThat(mentions.occurrences())
                .extracting(IssueMentions.Occurrence::field)
                .containsExactly("body", "body");
        // Issue 7 and merge request 7 are different work on GitLab.
        long repository = fixture.project().getId();
        var stored = context.getBean(StoredWorkReader.class);
        assertThat(stored.issues(repository, mentions.numbers()))
                .extracting(found -> found.work().id())
                .containsExactly(issue);
        assertThat(stored.changesNumbered(repository, mentions.numbers())).isEmpty();

        assertThat(sources.changeAuthors(pinned)).isPresent();
        commitsNameTheirAuthor(UUID.randomUUID() + "@example.com");
        assertThat(sources.changeAuthors(pinned)).isEmpty();
        commitsNameTheirAuthor(address);
        mirrorHolds(false);
        assertThat(sources.changeAuthors(pinned)).isEmpty();
        assertThat(sources.issueMentions(pinned, true)).hasValueSatisfying(words -> {
            assertThat(words.commits()).isFalse();
            assertThat(words.numbers()).containsExactly(7, 9);
        });
    }

    private void mirrorHolds(boolean range) {
        when(git.isRepositoryCloned(any())).thenReturn(range);
        when(git.commitExists(any(), anyString())).thenReturn(range);
    }

    private void commitsNameTheirAuthor(String address) {
        doAnswer(call -> {
                    call.<Consumer<CommitSignature>>getArgument(3)
                            .accept(new CommitSignature("a".repeat(40), address, address, "Change"));
                    return null;
                })
                .when(git)
                .forEachCommitSignature(any(), anyString(), anyString(), any());
    }

    private ProviderUser author(ItemRef pullRef) {
        return users.findById(Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT m.author_id FROM gitlab.merge_request m WHERE m.id=?",
                        Long.class,
                        StoredWorkFixtures.mirrorId(pullRef))))
                .orElseThrow();
    }

    private record Fixture(long workspaceId, Project project, long connectionId) {}

    private Fixture fixture() {
        String slug = "scm-fetch-" + UUID.randomUUID();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, URL)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, URL)));
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                URL);
        var project = new Project();
        project.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        project.setServerId(Objects.requireNonNull(provider.getId()));
        project.setName("source");
        project.setPathWithNamespace(slug + "/source");
        project.setWebUrl(URL + "/" + slug + "/source");
        project.setDefaultBranch("main");
        project.setVisibility(ProjectVisibility.PUBLIC);
        project = projects.saveAndFlush(project);
        long connectionId = WorkspaceTestFixtures.sourceId(workspace.getId());
        WorkFixtures.registerServer(workspace.getId(), connectionId);
        var row = new ConnectedProject();
        row.setWorkspaceId(workspace.getId());
        row.setConnectionId(connectionId);
        row.setServerId(project.getServerId());
        row.setPathWithNamespace(project.getPathWithNamespace());
        row.setNativeId(project.getNativeId());
        connected.saveAndFlush(row);
        return new Fixture(workspace.getId(), project, connectionId);
    }

    private ItemRef pullRequestItem(Fixture fixture) {
        var project = fixture.project();
        var root = repositoryItem(fixture);
        var author = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "author-" + UUID.randomUUID(),
                providers.findById(project.getServerId()).orElseThrow()));
        var pull = new MergeRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setServerId(project.getServerId());
        pull.setProject(project);
        pull.setIid(7);
        pull.setTitle("A pull request");
        pull.setDescription("Description");
        pull.setState(MergeRequest.State.OPENED);
        pull.setAuthor(author);
        pull.setWebUrl(project.getWebUrl() + "/-/merge_requests/7");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setHeadSha("a".repeat(40));
        pull.setBaseSha("b".repeat(40));
        pull.setSourceBranch("topic");
        pull.setTargetBranch("main");
        pull = pulls.saveAndFlush(pull);
        return StoredWorkFixtures.selectWork(root.workspaceId(), root.itemId(), pull.getId());
    }

    private ItemRef repositoryItem(Fixture fixture) {
        return StoredWorkFixtures.selectPlace(
                fixture.workspaceId(), fixture.connectionId(), fixture.project().getId());
    }
}
