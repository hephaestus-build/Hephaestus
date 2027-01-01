package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withAccountPath;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withGrant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionWriter;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabSelectedMembershipProjection;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupSync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Groups;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabelSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestoneSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectMemberSync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Projects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.subissue.GitLabSubIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabDeletionSweepService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabRepositorySync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.status.GitLabIntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.context.sync.StoredSyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.context.sync.SyncTestSchedules;
import de.tum.cit.aet.hephaestus.context.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

/** Runs the first read over the one GitLab sync body and real job transactions; provider responses are controlled. */
class GitLabLifecycleSyncCancellationIntegrationTest extends AbstractWorkspaceIntegrationTest
        implements ServiceWorkspace {
    private static final OffsetDateTime AFTER_THE_LAST_CHANGE = OffsetDateTime.parse("2026-03-01T00:00:00Z");

    @Autowired
    private OrganizationJobAspect organizationJobs;

    @Autowired
    private GitLabProjectAdmission projectAdmission;

    @Autowired
    private GitLabReadProgress progress;

    @Autowired
    private ProjectObservationStore observations;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private GitLabItemRetryRepository retries;

    @Autowired
    private ProjectRepository storedProjects;

    @Autowired
    private ConnectedProjectRepository connectedProjects;

    @Autowired
    private ConnectedProjects toolProjects;

    @Autowired
    private WorkspaceLookup workspaceLookup;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private SyncTargetProvider syncTargetProvider;

    @Autowired
    private RecentRepositoryReads recentReads;

    @Autowired
    private SyncJobService jobService;

    @Autowired
    private SyncJobRepository jobRepository;

    @Autowired
    private SyncStatusService statusService;

    @Autowired
    private GitLabOrganizationLinkService organizationLinkService;

    @Autowired
    private GitLabRepositoryMonitors repositoryMonitors;

    @Autowired
    private RepositorySources repositorySources;

    @Autowired
    private SyncContextProvider syncContextProvider;

    @Autowired
    private SyncSchedulerProperties syncSchedulerProperties;

    @Autowired
    private Groups groupStore;

    @Autowired
    private Projects projectStore;

    @Autowired
    private GitLabGraphQlResponseHandler graphQlResponseHandler;

    @Autowired
    private GitLabSyncProperties gitLabProperties;

    @Autowired
    private IdentityProviderLookup identityProviders;

    private final GitLabGroupSyncService groups = mock(GitLabGroupSyncService.class);
    private final GitLabIssueSyncService issues = mock(GitLabIssueSyncService.class);
    private final GitLabMergeRequestSyncService mergeRequests = mock(GitLabMergeRequestSyncService.class);
    private final GroupSync teams = mock(GroupSync.class);
    private final ActiveConnections discoveryConfig = mock(ActiveConnections.class, CALLS_REAL_METHODS);

    private final ConnectionStatus connectionStatus = mock();
    private GitLabProjectSyncService projects = mock(GitLabProjectSyncService.class);
    // The sync services a test adds; each one it leaves null skips its phase.
    private @Nullable GitLabGroupSyncService groupSync;
    private @Nullable GitLabLabelSyncService labelSync;
    private @Nullable GitLabMilestoneSyncService milestoneSync;
    private @Nullable ProjectMemberSync memberSync;
    private @Nullable GitLabSubIssueSyncService subIssueSync;
    private @Nullable GitLabSelectedMembershipProjection selectedMembers;
    private final List<Long> processedRepositories = new ArrayList<>();
    private Workspace workspace;
    private Connection connection;
    private GitLabConfig gitLabConfig;
    private Project first;
    private Project second;
    private GitLabInitializationService initialization;
    private Instant priorSuccessfulAt;

    @Autowired
    private GitLabIssueRepository issueRows;

    @Autowired
    private MergeRequestRepository mergeRequestRows;

    @Autowired
    private GitLabIssueProcessor issueWriter;

    @Autowired
    private GitLabMergeRequestProcessor mergeRequestWriter;

    @Autowired
    private GitLabDiscussionWriter discussionWriter;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private SyncConnections connections;

    @Autowired
    private SyncRequests requests;

    @Autowired
    private SyncRunRepository runs;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    private @Nullable GitLabScopeSync scopeSync;

    @BeforeEach
    void setUp() {
        workspace = createWorkspace(
                "initial-cancel",
                "Initial cancellation",
                "initial-group",
                AccountType.ORG,
                persistUser("initial-owner"));
        gitLabConfig = new GitLabConfig("https://gitlab.com", 42L, null);
        connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, gitLabConfig);

        ConnectionFixtures.confirmRoot(
                connection,
                new Connection.Root(42L, AccountType.ORG, Objects.requireNonNull(workspace.getAccountLogin()), null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connectionRepository.saveAndFlush(connection);
        first = monitoredRepository("initial-group/a", 901L);
        second = monitoredRepository("initial-group/b", 902L);
        assertThat(connectedProjects.findProjects(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId())))
                .extracting(Project::getId)
                .containsExactly(first.getId(), second.getId());

        new StoredSyncJob(requests, jobService, transactions)
                .run(
                        new SyncJobRequest(
                                workspace.getId(),
                                connection.getId(),
                                IntegrationKind.GITLAB,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.MANUAL,
                                null),
                        handle -> {});
        priorSuccessfulAt = Objects.requireNonNull(
                statusService.getStatus(workspace.getId(), connection.getId()).lastSuccessfulSyncAt());

        when(issues.syncIssues(anyLong(), any(Project.class), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Project repository = invocation.getArgument(1);
                    processedRepositories.add(repository.getId());
                    return new RecentSyncResult(SyncResult.completed(1), null);
                });
        when(mergeRequests.syncMergeRequests(anyLong(), any(Project.class), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(1), null));
        when(teams.sync(workspace.getId())).thenReturn(new GroupSync.Result(0, true, null, true));
        when(groups.syncGroupProjects(workspace.getId(), workspace.getAccountLogin(), gitLabConfig.serverUrl()))
                .thenReturn(GitLabSyncResult.completed(List.of(first, second), 1, 0, 0));
        initialization = initializationWith(syncTargetProvider, discoveryConfig);
    }

    @Test
    void shouldStoreAnUnchangedIssueAndMergeRequestOnTheNextRead() {
        long id = workspace.getId();
        var failedIssue = mock(GitLabIssueProcessor.class);
        var failedMerge = mock(GitLabMergeRequestProcessor.class);
        when(failedIssue.processFromSync(any(), any())).thenThrow(new IllegalStateException("store refused"));
        when(failedMerge.processFromSync(any(), any())).thenThrow(new IllegalStateException("store refused"));
        readWork(failedIssue, failedMerge, null, 1);

        assertThat(progress.waitingItems(id)).isEqualTo(2);
        assertThat(issueRows.findByProject_IdAndIidAndDeletedAtIsNull(first.getId(), 1))
                .isEmpty();
        assertThat(mergeRequestRows.findByProject_IdAndIidAndDeletedAtIsNull(first.getId(), 1))
                .isEmpty();
        readWork(issueWriter, mergeRequestWriter, AFTER_THE_LAST_CHANGE, 1);
        assertThat(issueRows.findByProject_IdAndIidAndDeletedAtIsNull(first.getId(), 1))
                .isPresent();
        assertThat(mergeRequestRows.findByProject_IdAndIidAndDeletedAtIsNull(first.getId(), 1))
                .isPresent();
        assertThat(progress.waitingItems(id)).isZero();
    }

    /**
     * The upgrade takes the words and the author from work that was never read whole and from edited notes, and leaves
     * the numbers to read. One sync brings all of it back, also when the numbers need more than one page. It leaves
     * erased and deleted work as it is.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldListWorkAgainThatTheUpgradeLeftWithoutItsWords(boolean reconnected) {
        int last = 12;
        var owner = PostgreSQLTestContainer.ownerJdbc();
        String shown = """
                SELECT f.kind,CAST(f.iid AS text) AS iid,
                       f.title IS NOT NULL AND f.web_url IS NOT NULL AND NOT f.authored_text_erased AS visible,
                       f.title,f.web_url AS url,p.login,n.native_id AS note,n.body,writer.login AS writer
                FROM (
                    SELECT 'gitlab.work_item' AS kind,id,project_id,iid,title,web_url,author_id,authored_text_erased FROM gitlab.issue
                    UNION ALL
                    SELECT 'gitlab.merge_request',id,project_id,iid,title,web_url,author_id,authored_text_erased FROM gitlab.merge_request
                ) f LEFT JOIN provider_user p ON p.id=f.author_id
                LEFT JOIN gitlab.note n ON (f.kind='gitlab.work_item' AND n.issue_id=f.id)
                    OR (f.kind='gitlab.merge_request' AND n.merge_request_id=f.id)
                LEFT JOIN provider_user writer ON writer.id=n.author_id WHERE f.project_id=?
                ORDER BY f.kind,f.id,n.native_id
                """;
        readWork(issueWriter, mergeRequestWriter, null, last);
        var before = owner.queryForList(shown, first.getId());
        assertThat(before)
                .hasSize(2 * last)
                .allSatisfy(work -> assertThat(work)
                        .containsEntry("visible", true)
                        .containsEntry("login", "author")
                        .containsEntry("writer", "commenter"));
        for (String table : List.of("issue", "merge_request")) {
            String ofProject = " WHERE project_id = " + first.getId();
            String notes = " WHERE " + table + "_id IN (SELECT id FROM gitlab." + table + ofProject;
            owner.update("UPDATE gitlab.note SET author_id = NULL, body = NULL" + notes + ")");
            owner.update("UPDATE gitlab.note SET authored_text_erased = TRUE" + notes + " AND iid = 2)");
            owner.update("UPDATE gitlab." + table
                    + " SET author_id = NULL, title = NULL, description = NULL, web_url = NULL" + ofProject);
            owner.update("UPDATE gitlab." + table + " SET deleted_at = now()" + ofProject + " AND iid = 3");
            owner.update("UPDATE gitlab." + table + " SET authored_text_erased = TRUE" + ofProject + " AND iid = 4");
        }
        if (reconnected) {
            // The upgrade can name the numbers only for a project that is connected at that time.
            connectedProjects.delete(monitor(first));
            assertThat(progress.waitingItems(workspace.getId())).isZero();
            transactions.executeWithoutResult(status -> assertThat(toolProjects.add(
                            workspace.getId(),
                            WorkspaceTestFixtures.sourceId(workspace.getId()),
                            first.getPathWithNamespace(),
                            first.getNativeId()))
                    .isPresent());
        } else {
            var read = projectAdmission.capture(workspace.getId(), first).orElseThrow();
            for (int iid = 1; iid <= last; iid++) {
                if (iid == 3 || iid == 4) continue;
                progress.retryLater(read, SyncCursorKind.ISSUE, iid);
                progress.retryLater(read, SyncCursorKind.PULL_REQUEST, iid);
            }
        }
        assertThat(progress.waitingItems(workspace.getId())).isEqualTo(2 * (last - 2));
        var upgraded = owner.queryForList(shown, first.getId());
        assertThat(upgraded).allSatisfy(work -> assertThat(work).containsEntry("visible", false));

        var asked = readWork(issueWriter, mergeRequestWriter, AFTER_THE_LAST_CHANGE, last);

        assertThat(asked).hasSize(2 * (last - 2)).doesNotHaveDuplicates();
        assertThat(progress.waitingItems(workspace.getId())).isZero();
        var after = owner.queryForList(shown, first.getId());
        assertThat(after)
                .filteredOn(work -> !Set.of("2", "3", "4").contains(work.get("iid")))
                .isEqualTo(before.stream()
                        .filter(work -> !Set.of("2", "3", "4").contains(work.get("iid")))
                        .toList());
        assertThat(after)
                .filteredOn(work -> "2".equals(work.get("iid")))
                .hasSize(2)
                .allSatisfy(work -> assertThat(work)
                        .containsEntry("visible", true)
                        .containsEntry("login", "author")
                        .containsEntry("body", null)
                        .containsEntry("writer", null));
        assertThat(after)
                .filteredOn(work -> Set.of("3", "4").contains(work.get("iid")))
                .isEqualTo(upgraded.stream()
                        .filter(work -> Set.of("3", "4").contains(work.get("iid")))
                        .toList());
    }

    /**
     * Reads the issues and merge requests 1 to {@code last}, each with one note. GitLab gives them only without a lower
     * time limit, or when the read names their numbers.
     *
     * @return the kind and number of each item that a read named
     */
    private List<String> readWork(
            GitLabIssueProcessor issueStore,
            GitLabMergeRequestProcessor mergeRequestStore,
            @Nullable OffsetDateTime after,
            int last) {
        long id = workspace.getId();
        var asked = new ArrayList<String>();
        var client = mock(GitLabGraphQlClientProvider.class);
        // So few requests are left that a page is at its smallest.
        when(client.getRateLimitRemaining(id)).thenReturn(1);
        var gitLab = ScriptedGraphQlClient.of(request -> {
            var project = switch (request.document()) {
                case "GetProjectIssues" -> Map.of("issues", work("Issue", request, last, asked));
                case "GetProjectMergeRequests" -> Map.of("mergeRequests", work("MergeRequest", request, last, asked));
                case "GetIssueNotes" ->
                    Map.of(
                            "issue",
                            Map.of(
                                    "id",
                                    "gid://gitlab/Issue/300" + request.text("iid"),
                                    "notes",
                                    whole(List.of(note("40" + request.text("iid"))))));
                case "GetMergeRequestDiscussions" ->
                    Map.of(
                            "mergeRequest",
                            Map.of(
                                    "id",
                                    "gid://gitlab/MergeRequest/300" + request.text("iid"),
                                    "discussions",
                                    whole(List.of(Map.of(
                                            "id",
                                            "gid://gitlab/Discussion/abc" + request.text("iid"),
                                            "notes",
                                            whole(List.of(note("50" + request.text("iid")))))))));
                default -> throw new IllegalStateException("Unexpected read: " + request.document());
            };
            var named = new HashMap<String, Object>(project);
            named.put("id", "gid://gitlab/Project/901");
            return Mono.just(GraphQlResponses.of(Map.of("project", named), List.of()));
        });
        when(client.forScope(eq(id), any())).thenReturn(gitLab);
        when(client.forConnection(eq(id), any(), any())).thenReturn(gitLab);
        var lists = new GitLabListReader(client, graphQlResponseHandler, gitLabProperties);
        new GitLabIssueSyncService(
                        client,
                        graphQlResponseHandler,
                        issueStore,
                        new GitLabNoteSyncService(
                                client,
                                graphQlResponseHandler,
                                discussionWriter,
                                gitLabProperties,
                                projectAdmission,
                                issueRows),
                        gitLabProperties,
                        projectAdmission,
                        progress,
                        lists)
                .syncIssues(id, first, after);
        new GitLabMergeRequestSyncService(
                        client,
                        graphQlResponseHandler,
                        mergeRequestStore,
                        new GitLabDiscussionSyncService(
                                client,
                                graphQlResponseHandler,
                                discussionWriter,
                                gitLabProperties,
                                projectAdmission,
                                mergeRequestRows),
                        mock(),
                        gitLabProperties,
                        mock(),
                        projectAdmission,
                        progress,
                        lists)
                .syncMergeRequests(id, first, after);
        return asked;
    }

    private static Map<String, Object> work(
            String kind, ScriptedGraphQlClient.Request request, int last, List<String> asked) {
        boolean issue = kind.equals("Issue");
        String updated = "2026-02-01T10:00:00Z";
        List<Object> nodes = new ArrayList<>();
        for (int iid = 1; iid <= last; iid++) {
            boolean named = request.variables().get("iids") instanceof List<?> numbers
                    && numbers.contains(Integer.toString(iid));
            if (named) asked.add(kind + iid);
            else if (request.variables().get("iids") != null
                    || request.variables().get("updatedAfter") != null) continue;
            nodes.add(Map.of(
                    "id",
                    "gid://gitlab/" + kind + "/300" + iid,
                    "iid",
                    Integer.toString(iid),
                    "title",
                    kind + " " + iid,
                    "state",
                    issue ? "closed" : "opened",
                    "createdAt",
                    updated,
                    "updatedAt",
                    updated,
                    "userNotesCount",
                    1,
                    "webUrl",
                    "https://gitlab.com/initial-group/a/-/" + (issue ? "issues/" : "merge_requests/") + iid,
                    "author",
                    Map.of("id", "gid://gitlab/User/77", "username", "author", "name", "Author")));
        }
        return whole(nodes);
    }

    private static Map<String, Object> note(String id) {
        return Map.of(
                "id",
                "gid://gitlab/Note/" + id,
                "body",
                "Words of " + id,
                "system",
                false,
                "internal",
                false,
                "createdAt",
                "2026-02-01T10:00:00Z",
                "updatedAt",
                "2026-02-01T11:00:00Z",
                "author",
                Map.of("id", "gid://gitlab/User/78", "username", "commenter", "name", "Commenter"));
    }

    private static Map<String, Object> whole(List<?> nodes) {
        return Map.of("count", nodes.size(), "pageInfo", Map.of("hasNextPage", false), "nodes", nodes);
    }

    @Test
    void shouldShowHowManyGitLabItemsStillWaitInTheJobsOutcome() {
        var read = projectAdmission.capture(workspace.getId(), first).orElseThrow();
        progress.retryLater(read, SyncCursorKind.ISSUE, 3);
        progress.retryLater(read, SyncCursorKind.PULL_REQUEST, 7);
        runInitial();

        assertThat(lastJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(lastJob().getProgress())
                .containsEntry(SyncProgress.KEY_CURRENT_STEP, "GitLab items that the next sync must read again: 2.");
        assertRepositoryCompleted(first);
        assertRepositoryCompleted(second);

        progress.resolved(read, SyncCursorKind.ISSUE, List.of(3));
        progress.resolved(read, SyncCursorKind.PULL_REQUEST, List.of(7));
        runInitial();
        assertSuccessfulJob();
    }

    @Test
    void shouldRotateFailedNumbersWithinEachProjectAndRemoveThemWithTheirMonitorOrWorkspace() {
        long id = workspace.getId();
        var a = projectAdmission.capture(id, first).orElseThrow();
        var b = projectAdmission.capture(id, second).orElseThrow();
        var other =
                createWorkspace("other-retries", "Other", "other-group", AccountType.ORG, persistUser("other-owner"));
        progress.retryLater(a, SyncCursorKind.ISSUE, 3);
        progress.retryLater(a, SyncCursorKind.ISSUE, 4);
        progress.retryLater(a, SyncCursorKind.PULL_REQUEST, 3);
        progress.retryLater(b, SyncCursorKind.ISSUE, 3);
        assertThat(progress.waitingItems(id)).isEqualTo(4);
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(other.getId());
            assertThat(retries.countByWorkspaceId(id)).isZero();
        });
        Instant run = progress.databaseTime();
        assertThat(progress.retryPage(a, SyncCursorKind.ISSUE, run, 1)).containsExactly(3);
        assertThat(progress.retryPage(a, SyncCursorKind.ISSUE, run, 1)).containsExactly(4);
        assertThat(progress.retryPage(a, SyncCursorKind.ISSUE, run, 1))
                .as("a run asks for each number once")
                .isEmpty();
        assertThat(progress.retryPage(a, SyncCursorKind.ISSUE, progress.databaseTime(), 1))
                .containsExactly(3);
        progress.resolved(a, SyncCursorKind.ISSUE, List.of(3));
        assertThat(progress.waitingItems(id)).isEqualTo(3);
        assertThat(progress.retryPage(a, SyncCursorKind.PULL_REQUEST, run, 1)).containsExactly(3);
        assertThat(progress.retryPage(b, SyncCursorKind.ISSUE, run, 1)).containsExactly(3);
        connectedProjects.delete(monitor(first));
        assertThat(progress.waitingItems(id)).isOne();
        assertThat(lifecycle.purgeAgain(id)).isTrue();
        assertThat(progress.waitingItems(id)).isZero();
    }

    @Test
    void shouldRefuseBothThePageAndItsRetryNumberWhenAnotherServerTookTheJob() {
        long id = workspace.getId();
        var read = projectAdmission.capture(id, first).orElseThrow();
        AtomicBoolean checked = new AtomicBoolean();
        var processor = mock(GitLabIssueProcessor.class);
        var client = mock(GitLabGraphQlClientProvider.class);
        when(client.getRateLimitRemaining(id)).thenReturn(100);
        when(client.forScope(eq(id), any())).thenReturn(ScriptedGraphQlClient.of(request -> {
            assertThat(request.document()).isEqualTo("GetProjectIssues");
            // Another server claims the job while the first one waits for the page.
            assertThat(jdbc.update(
                            "UPDATE sync_job SET held_by = ? WHERE workspace_id = ? AND status = 'RUNNING'",
                            UUID.randomUUID(),
                            id))
                    .isOne();
            var node = Map.of(
                    "id",
                    "gid://gitlab/Issue/3003",
                    "iid",
                    "3",
                    "title",
                    "Issue #3",
                    "state",
                    "opened",
                    "confidential",
                    false,
                    "userNotesCount",
                    0);
            return Mono.just(GraphQlResponses.of(
                    Map.of(
                            "project",
                            Map.of(
                                    "id",
                                    "gid://gitlab/Project/901",
                                    "issues",
                                    Map.of(
                                            "count",
                                            1,
                                            "pageInfo",
                                            Map.of("hasNextPage", false),
                                            "nodes",
                                            List.of(node)))),
                    List.of()));
        }));
        var listing = new GitLabIssueSyncService(
                client,
                graphQlResponseHandler,
                processor,
                mock(),
                gitLabProperties,
                projectAdmission,
                progress,
                new GitLabListReader(client, graphQlResponseHandler, gitLabProperties));
        new StoredSyncJob(requests, jobService, transactions).run(initialRequest(), handle -> {
            assertThatThrownBy(() -> listing.syncIssues(id, first, null, null, read))
                    .isInstanceOf(SyncRunLostException.class);
            assertThatThrownBy(() -> progress.retryLater(read, SyncCursorKind.ISSUE, 3))
                    .isInstanceOf(SyncRunLostException.class);
            assertThatThrownBy(() ->
                            progress.checkpoint(read, SyncCursorKind.ISSUE, new RecentWindow("lost", Instant.now())))
                    .isInstanceOf(SyncRunLostException.class);
            assertThatThrownBy(() -> initialization.syncNewConnection(id, handle))
                    .isInstanceOf(SyncRunLostException.class);
            checked.set(true);
        });
        assertThat(checked).isTrue();
        verifyNoInteractions(processor);
        verify(projects, never()).persistProject(any(), anyLong(), any());
        assertThat(progress.waitingItems(id)).isZero();
        assertThat(monitor(first).getIssueRecentCursor()).isNull();
        assertRepositoryUnchanged(first);
    }

    private SyncJobRequest initialRequest() {
        return new SyncJobRequest(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITLAB,
                SyncJobType.INITIAL,
                SyncJobTrigger.LIFECYCLE,
                null);
    }

    private GitLabIntegrationSyncRunner runner() {
        return new GitLabIntegrationSyncRunner(
                initialization, Objects.requireNonNull(scopeSync), recentReads, mock(), syncSchedulerProperties);
    }

    private SyncRuns server(SyncJobService jobs) {
        var runner = runner();
        var scheduled = new AspectJProxyFactory(new SyncRuns(
                jobs,
                runs,
                jobRepository,
                connections,
                requests,
                transactions,
                new TaskExecutorAdapter(Runnable::run),
                SyncTestSchedules.of(connections, Map.of(IntegrationKind.GITLAB, runner))));
        scheduled.setProxyTargetClass(true);
        // The pass of the schedule selects its organizations itself.
        scheduled.addAspect(organizationJobs);
        return scheduled.getProxy();
    }

    private SyncJob startNewProjectRead(SyncJobService jobs) {
        var request = new SyncJobRequest(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITLAB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.SYSTEM,
                null);
        var job = server(jobs).request(request, null).orElseThrow();
        return jobRepository.findById(job.getId()).orElseThrow();
    }

    @Test
    void shouldKeepTheInitialJobPendingWhenShutdownInterruptsSelectedProjectGrants() {
        var previous = new SyncJobService(jobRepository, runs, connections, requests, transactions);
        var members = mock(GitLabSelectedMembershipProjection.class);
        when(members.project(workspace.getId())).thenAnswer(call -> {
            previous.stop();
            Thread.currentThread().interrupt();
            return GitLabSelectedMembershipProjection.Outcome.UNKNOWN;
        });
        selectedMembers = members;
        groupSync = groups;
        initialization = initializationWith(syncTargetProvider, activeDiscoveryConfig());

        var job = server(previous).request(initialRequest(), null).orElseThrow();

        verify(members).project(workspace.getId());
        assertThat(jobRepository.findById(job.getId()).orElseThrow().getStatus())
                .isEqualTo(SyncJobStatus.PENDING);
    }

    @Test
    void shouldKeepTheCursorWithoutAnErrorWhenShutdownInterruptsTheSecondPage() {
        long id = workspace.getId();
        var previous = new SyncJobService(jobRepository, runs, connections, requests, transactions);
        var read = projectAdmission.capture(id, first).orElseThrow();
        progress.checkpoint(read, SyncCursorKind.ISSUE, new RecentWindow("second", progress.databaseTime()));
        var client = mock(GitLabGraphQlClientProvider.class);
        when(client.getRateLimitRemaining(id)).thenReturn(100);
        when(client.forScope(eq(id), any())).thenReturn(ScriptedGraphQlClient.of(request -> {
            assertThat(request.variables().get("after")).isEqualTo("second");
            previous.stop();
            Thread.currentThread().interrupt();
            return Mono.error(new IllegalStateException("Server stopped"));
        }));
        var listing = new GitLabIssueSyncService(
                client,
                graphQlResponseHandler,
                issueWriter,
                mock(),
                gitLabProperties,
                projectAdmission,
                progress,
                new GitLabListReader(client, graphQlResponseHandler, gitLabProperties));
        doAnswer(call -> listing.syncIssues(id, first, null, call.getArgument(3), call.getArgument(4)))
                .when(issues)
                .syncIssues(eq(id), eq(first), any(), any(), any());

        assertThat(startNewProjectRead(previous).getStatus()).isEqualTo(SyncJobStatus.PENDING);
        assertThat(monitor(first).getIssueRecentCursor()).isEqualTo("second");
        assertThat(monitor(first).getRecentSyncError()).isNull();
        verifyNoInteractions(mergeRequests);
    }

    @Test
    void shouldLeaveAProjectWithoutARepositoryForTheScheduledSync() {
        var monitor = new ConnectedProject();
        long workspaceId = workspace.getId();
        long connectionId = connection.getId();
        monitor.setWorkspaceId(workspaceId);
        monitor.setConnectionId(connectionId);
        monitor.setServerId(first.getServerId());
        monitor.setNativeId(909090L);
        monitor.setPathWithNamespace(workspace.getAccountLogin() + "/waiting");
        long monitorId =
                Objects.requireNonNull(connectedProjects.saveAndFlush(monitor).getId());
        var server = server(jobService);

        assertThat(recentReads.waitingRepositories(workspaceId, connectionId, IntegrationKind.GITLAB, null))
                .anyMatch(target -> target.id() == monitorId);
        server.sourceAdded(connection.toRef());

        assertThat(lastJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(connectedProjects.findById(monitorId).orElseThrow().getRecentSyncError())
                .isNotBlank();
        assertThat(recentReads.waitingRepositories(workspaceId, connectionId, IntegrationKind.GITLAB, null))
                .noneMatch(target -> target.id() == monitorId);
    }

    @Test
    void shouldReadANewConnectionDespiteARecentSuccessfulJob() {

        runInitial();

        assertThat(processedRepositories).containsExactly(first.getId(), second.getId());
        assertRepositoryCompleted(first);
        assertRepositoryCompleted(second);
        assertThat(lastJob().getType()).isEqualTo(SyncJobType.INITIAL);
        assertSuccessfulJob();
    }

    @Test
    void shouldRecordCancelledWithoutAdvancingSuccessfulTimeWhenNextRepositoryIsSkipped() {
        when(issues.syncIssues(eq(workspace.getId()), any(Project.class), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Project repository = invocation.getArgument(1);
                    processedRepositories.add(repository.getId());
                    requestCancellation();
                    return new RecentSyncResult(SyncResult.completed(1), null);
                });

        runInitial();

        assertThat(processedRepositories).containsExactly(first.getId());
        assertRepositoryCompleted(first);
        assertRepositoryUnchanged(second);
        SyncJob job = lastJob();
        assertThat(job.isCancelRequested()).isTrue();
        assertThat(job.getErrorSummary()).isNull();
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        assertThat(statusService
                        .getStatus(workspace.getId(), connection.getId())
                        .lastSuccessfulSyncAt())
                .isEqualTo(priorSuccessfulAt);
    }

    @Test
    void shouldKeepSuccessfulCompletionWhenNoCancellationIsRequested() {
        runInitial();

        assertThat(processedRepositories).containsExactly(first.getId(), second.getId());
        assertRepositoryCompleted(first);
        assertRepositoryCompleted(second);
        assertSuccessfulJob();
        assertThat(lastJob().isCancelRequested()).isFalse();
    }

    @Test
    void shouldKeepSuccessfulCompletionWhenCancellationArrivesAfterLastRepositoryCheckpoint() {
        doAnswer(invocation -> {
                    requestCancellation();
                    return null;
                })
                .when(teams)
                .applyProjectMembers(eq(workspace.getId()), any());

        runInitial();

        assertThat(processedRepositories).containsExactly(first.getId(), second.getId());
        assertRepositoryCompleted(first);
        assertRepositoryCompleted(second);
        assertThat(lastJob().isCancelRequested()).isTrue();
        assertSuccessfulJob();
    }

    @Test
    void shouldKeepRealFailureWhenCancellationWasRequestedButNoCheckpointStoppedWork() {
        SyncTargetProvider failingTargets = mock(SyncTargetProvider.class, delegatesTo(syncTargetProvider));
        doAnswer(invocation -> {
                    requestCancellation();
                    throw new IllegalStateException("Sync eligibility check failed");
                })
                .when(failingTargets)
                .isScopeActiveForSync(workspace.getId(), IntegrationKind.GITLAB);
        initialization = initializationWith(failingTargets, mock(ActiveConnections.class, CALLS_REAL_METHODS));

        runInitial();

        assertThat(processedRepositories).isEmpty();
        assertRepositoryUnchanged(first);
        assertRepositoryUnchanged(second);
        SyncJob job = lastJob();
        assertThat(job.isCancelRequested()).isTrue();
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.FAILED);
        assertThat(job.getErrorSummary()).contains("Sync eligibility check failed");
        assertThat(statusService
                        .getStatus(workspace.getId(), connection.getId())
                        .lastSuccessfulSyncAt())
                .isEqualTo(priorSuccessfulAt);
    }

    /** A scope that cannot sync after initialization warns and asks the provider for nothing. */
    @Test
    void shouldWarnAndCallNoProviderWhenTheScopeCannotSyncAfterInitialization() {
        SyncTargetProvider refusedTargets = mock(SyncTargetProvider.class, delegatesTo(syncTargetProvider));
        doReturn(Optional.empty()).when(refusedTargets).getSyncSession(workspace.getId(), IntegrationKind.GITLAB);
        initialization = initializationWith(refusedTargets, mock(ActiveConnections.class, CALLS_REAL_METHODS));

        runInitial();

        assertThat(processedRepositories).isEmpty();
        verifyNoInteractions(teams);
        assertRepositoryUnchanged(first);
        assertRepositoryUnchanged(second);
        SyncJob job = lastJob();
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(job.getErrorSummary()).isNull();
        assertThat(job.getProgress())
                .containsEntry(SyncProgress.KEY_CURRENT_STEP, "Sync eligibility check did not complete.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"partial", "unavailable"})
    void shouldRecordWarningsAndKeepPrimaryProgressWhenDiscoveryIsIncomplete(String discovery) {
        if (discovery.equals("partial")) {
            when(groups.syncGroupProjects(workspace.getId(), workspace.getAccountLogin(), gitLabConfig.serverUrl()))
                    .thenReturn(GitLabSyncResult.withErrors(List.of(first), 1, 1, 0, 0));
        } else {
            when(groups.syncGroupProjects(workspace.getId(), workspace.getAccountLogin(), gitLabConfig.serverUrl()))
                    .thenThrow(new IllegalStateException("Project discovery unavailable"));
        }
        groupSync = groups;
        initialization = initializationWith(syncTargetProvider, activeDiscoveryConfig());

        runInitial();

        assertRepositoryCompleted(first);
        assertRepositoryCompleted(second);
        SyncJob job = lastJob();
        assertSoftly(softly -> {
            softly.assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
            softly.assertThat(job.getType()).isEqualTo(SyncJobType.INITIAL);
            softly.assertThat(job.getTrigger()).isEqualTo(SyncJobTrigger.LIFECYCLE);
            softly.assertThat(job.getErrorSummary()).isNull();
        });
        assertThat(processedRepositories).containsExactly(first.getId(), second.getId());
    }

    @Test
    void shouldKeepCleanSuccessWhenDiscoveryCompletesWithTheProviderInbox() {
        groupSync = groups;
        initialization = initializationWith(syncTargetProvider, activeDiscoveryConfig());

        runInitial();

        assertRepositoryCompleted(first);
        assertRepositoryCompleted(second);
        assertSuccessfulJob();
        assertThat(processedRepositories).containsExactly(first.getId(), second.getId());
    }

    @ParameterizedTest
    @EnumSource(
            value = SyncTargetProvider.SyncType.class,
            names = {"LABELS", "MILESTONES", "COLLABORATORS"})
    void shouldPreserveFailedPhaseWatermarkAndWarnThenRecoverWhenTypedPhaseAborts(
            SyncTargetProvider.SyncType failedPhase) {
        var phases = List.of(
                SyncTargetProvider.SyncType.LABELS,
                SyncTargetProvider.SyncType.MILESTONES,
                SyncTargetProvider.SyncType.COLLABORATORS);
        Instant priorPhaseAt = Instant.parse("2020-01-01T00:00:00Z");
        for (Project repository : List.of(first, second)) {
            Long monitorId = monitor(repository).getId();
            for (var phase : phases) {
                syncTargetProvider.updateSyncTimestamp(monitorId, phase, priorPhaseAt);
            }
        }
        var labels = mock(GitLabLabelSyncService.class);
        var milestones = mock(GitLabMilestoneSyncService.class);
        var members = mock(ProjectMemberSync.class);
        when(labels.syncLabels(anyLong(), any(Project.class), any())).thenReturn(SyncResult.completed(1));
        when(milestones.syncMilestones(anyLong(), any(Project.class), any())).thenReturn(SyncResult.completed(1));
        when(milestones.syncGroupMilestones(workspace.getId())).thenReturn(SyncResult.completed(0));
        when(members.sync(anyLong(), any(Project.class), any())).thenReturn(SyncResult.completed(1));
        when(labels.syncLabels(eq(workspace.getId()), eq(first), any()))
                .thenReturn(
                        failedPhase == SyncTargetProvider.SyncType.LABELS
                                ? SyncResult.abortedError(1)
                                : SyncResult.completed(1),
                        SyncResult.completed(1));
        when(milestones.syncMilestones(eq(workspace.getId()), eq(first), any()))
                .thenReturn(
                        failedPhase == SyncTargetProvider.SyncType.MILESTONES
                                ? SyncResult.abortedError(1)
                                : SyncResult.completed(1),
                        SyncResult.completed(1));
        when(members.sync(eq(workspace.getId()), eq(first), any()))
                .thenReturn(
                        failedPhase == SyncTargetProvider.SyncType.COLLABORATORS
                                ? SyncResult.abortedError(1)
                                : SyncResult.completed(1),
                        SyncResult.completed(1));
        groupSync = groups;
        labelSync = labels;
        milestoneSync = milestones;
        memberSync = members;
        initialization = initializationWith(syncTargetProvider, activeDiscoveryConfig());

        runInitial();
        SyncJob incomplete = lastJob();
        ConnectedProject firstPass = monitor(first);
        ConnectedProject siblingPass = monitor(second);
        // A failed phase holds the repository's watermark, so the next run reads the repository again.
        assertThat(storedProjects.findById(first.getId()).orElseThrow().getLastSyncAt())
                .isNull();
        assertThat(firstPass.getSyncErrorSummary()).isNotNull();
        assertRepositoryCompleted(second);

        runInitial();
        SyncJob recovered = lastJob();
        ConnectedProject recovery = monitor(first);

        assertSoftly(softly -> {
            softly.assertThat(phaseTimestamp(firstPass, failedPhase)).isEqualTo(priorPhaseAt);
            softly.assertThat(incomplete.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
            softly.assertThat(firstPass.getIssuesSyncedAt()).isAfter(priorPhaseAt);
            softly.assertThat(firstPass.getMergeRequestsSyncedAt()).isAfter(priorPhaseAt);
            softly.assertThat(firstPass.getRepositorySyncedAt()).isNull();
            for (var phase : phases) {
                if (phase != failedPhase) {
                    softly.assertThat(phaseTimestamp(firstPass, phase)).isAfter(priorPhaseAt);
                }
                softly.assertThat(phaseTimestamp(siblingPass, phase)).isAfter(priorPhaseAt);
                softly.assertThat(phaseTimestamp(recovery, phase)).isAfter(priorPhaseAt);
            }
            softly.assertThat(recovered.getId()).isNotEqualTo(incomplete.getId());
            softly.assertThat(recovered.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        });
        assertRepositoryCompleted(first);
        assertSuccessfulJob();
        assertThat(processedRepositories).containsExactly(first.getId(), second.getId(), first.getId(), second.getId());
    }

    @Test
    void shouldRecordWarningsWithoutErasingPrimaryProgressWhenPostRepositoryPhaseAborts() {
        var subIssues = mock(GitLabSubIssueSyncService.class);
        when(subIssues.syncSubIssuesForRepository(anyLong(), any(Project.class), any()))
                .thenReturn(SyncResult.completed(0));
        when(subIssues.syncSubIssuesForRepository(eq(workspace.getId()), eq(first), any()))
                .thenReturn(SyncResult.abortedError(1));
        groupSync = groups;
        subIssueSync = subIssues;
        initialization = initializationWith(syncTargetProvider, activeDiscoveryConfig());

        runInitial();

        // The repository phases finished, so the watermarks move; the failed post-repository phase stays recorded.
        assertThat(storedProjects.findById(first.getId()).orElseThrow().getLastSyncAt())
                .isNotNull();
        assertThat(monitor(first).getIssuesSyncedAt()).isNotNull();
        assertThat(monitor(first).getMergeRequestsSyncedAt()).isNotNull();
        assertThat(monitor(first).getRepositorySyncedAt()).isNotNull();
        assertThat(monitor(first).getSyncErrorSummary()).contains("Sub-issue sync");
        assertRepositoryCompleted(second);
        assertThat(lastJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
    }

    @Test
    void shouldKeepConsumedCancellationWhenDiscoveryAlreadyReportedWarnings() {
        when(groups.syncGroupProjects(workspace.getId(), workspace.getAccountLogin(), gitLabConfig.serverUrl()))
                .thenReturn(GitLabSyncResult.withErrors(List.of(first), 1, 1, 0, 0));
        when(issues.syncIssues(eq(workspace.getId()), any(Project.class), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Project repository = invocation.getArgument(1);
                    processedRepositories.add(repository.getId());
                    requestCancellation();
                    return new RecentSyncResult(SyncResult.completed(1), null);
                });
        groupSync = groups;
        initialization = initializationWith(syncTargetProvider, activeDiscoveryConfig());

        runInitial();

        assertRepositoryCompleted(first);
        assertRepositoryUnchanged(second);
        SyncJob job = lastJob();
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        assertThat(job.isCancelRequested()).isTrue();
        assertThat(job.getErrorSummary()).isNull();
        assertThat(statusService
                        .getStatus(workspace.getId(), connection.getId())
                        .lastSuccessfulSyncAt())
                .isEqualTo(priorSuccessfulAt);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldApplyPrivateDirectMetadataWhenPerProjectRefreshFails(boolean staleRecursiveRead) {
        publishFirstProject();
        assertThat(storedProjects.findById(first.getId()).orElseThrow().getVisibility())
                .isEqualTo(ProjectVisibility.PUBLIC);
        var listingPasses = new ArrayList<Boolean>();
        var clientProvider = mock(GitLabGraphQlClientProvider.class);
        when(clientProvider.getRateLimitRemaining(workspace.getId())).thenReturn(100);
        when(clientProvider.forScope(eq(workspace.getId()), any())).thenReturn(ScriptedGraphQlClient.of(request -> {
            assertThat(request.document()).isEqualTo("GetGroupProjects");
            boolean recursive = Boolean.TRUE.equals(request.variables().get("includeSubgroups"));
            listingPasses.add(recursive);
            if (recursive && staleRecursiveRead) {
                // This refresh advances the generation after the listing took its snapshot and before its answer.
                publishFirstProject();
            }
            return Mono.just(projectListing(recursive ? "public" : "private"));
        }));
        groupSync = new GitLabGroupSyncService(
                clientProvider,
                graphQlResponseHandler,
                groupStore,
                projectStore,
                gitLabProperties,
                identityProviders,
                projectAdmission,
                organizationLinkService);
        initialization = initializationWith(syncTargetProvider, activeDiscoveryConfig());
        doThrow(new GitLabSyncException("Project refresh failed"))
                .when(projects)
                .fetchProjectById(workspace.getId(), first.getNativeId());

        runInitial();

        assertThat(listingPasses).containsExactly(true, false);
        verify(projects).fetchProjectById(workspace.getId(), first.getNativeId());
        assertThat(lastJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(storedProjects.findById(first.getId()).orElseThrow().getVisibility())
                .isEqualTo(ProjectVisibility.PRIVATE);
    }

    @Test
    void stalePrivateProjectAnswerKeepsTheNewerRename() {
        long serverId = first.getServerId();
        long nativeId = first.getNativeId();
        var older = observations
                .capture(workspace.getId(), serverId, WorkspaceTestFixtures.sourceId(workspace.getId()), null)
                .forRepository(nativeId);
        var newer = observations
                .capture(workspace.getId(), serverId, WorkspaceTestFixtures.sourceId(workspace.getId()), null)
                .forRepository(nativeId);
        String renamed = first.getPathWithNamespace() + "-renamed";
        projectStore.store(
                new GitLabProjectResponse(
                        "gid://gitlab/Project/" + nativeId,
                        renamed,
                        first.getName() + "-renamed",
                        gitLabConfig.serverUrl() + "/" + renamed,
                        null,
                        "private",
                        false,
                        null,
                        null,
                        null,
                        new GitLabProjectResponse.RepositoryInfo("release")),
                serverId,
                newer);

        projectStore.store(projectMetadata("private"), serverId, older);

        var repository = storedProjects.findById(first.getId()).orElseThrow();
        assertThat(repository.getPathWithNamespace()).isEqualTo(renamed);
        assertThat(repository.getDefaultBranch()).isEqualTo("release");
        assertThat(repository.getVisibility()).isEqualTo(ProjectVisibility.PRIVATE);
    }

    @Test
    void staleDuplicateDirectListingKeepsTheNewerRename() {
        long serverId = first.getServerId();
        long nativeId = first.getNativeId();
        String renamed = first.getPathWithNamespace() + "-renamed";
        var transport = mock(GitLabGraphQlClientProvider.class);
        when(transport.getRateLimitRemaining(workspace.getId())).thenReturn(100);
        when(transport.forScope(eq(workspace.getId()), any())).thenReturn(ScriptedGraphQlClient.of(request -> {
            if (Boolean.TRUE.equals(request.variables().get("includeSubgroups"))) {
                return Mono.just(projectListing("public"));
            }
            // The direct query already took its snapshot. A separate refresh commits the rename first.
            var newer = observations
                    .capture(workspace.getId(), serverId, WorkspaceTestFixtures.sourceId(workspace.getId()), null)
                    .forRepository(nativeId);
            projectStore.store(
                    new GitLabProjectResponse(
                            "gid://gitlab/Project/" + nativeId,
                            renamed,
                            first.getName() + "-renamed",
                            gitLabConfig.serverUrl() + "/" + renamed,
                            null,
                            "private",
                            false,
                            null,
                            null,
                            null,
                            new GitLabProjectResponse.RepositoryInfo("release")),
                    serverId,
                    newer);
            return Mono.just(projectListing("private"));
        }));
        var service = new GitLabGroupSyncService(
                transport,
                graphQlResponseHandler,
                groupStore,
                projectStore,
                gitLabProperties,
                identityProviders,
                projectAdmission,
                organizationLinkService);

        var result =
                service.syncGroupProjects(workspace.getId(), workspace.getAccountLogin(), gitLabConfig.serverUrl());

        assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
        verify(transport, times(2)).forScope(eq(workspace.getId()), any());
        var repository = storedProjects.findById(first.getId()).orElseThrow();
        assertThat(repository.getPathWithNamespace()).isEqualTo(renamed);
        assertThat(repository.getDefaultBranch()).isEqualTo("release");
        assertThat(repository.getVisibility()).isEqualTo(ProjectVisibility.PRIVATE);
    }

    private void publishFirstProject() {
        long serverId = first.getServerId();
        var read = syncTargetProvider.beginReadersProof(
                workspace.getId(), monitor(first).getId(), first.getNativeId(), serverId);
        assertThat(projectStore.store(projectMetadata("public"), serverId, read))
                .isNotNull();
    }

    private ClientGraphQlResponse projectListing(String visibility) {
        var response = mock(ClientGraphQlResponse.class, RETURNS_DEEP_STUBS);
        when(response.isValid()).thenReturn(true);
        when(response.getErrors()).thenReturn(List.of());
        when(response.field("group").toEntity(GitLabGroupResponse.class))
                .thenReturn(new GitLabGroupResponse(
                        "gid://gitlab/Group/42",
                        workspace.getAccountLogin(),
                        workspace.getAccountLogin(),
                        null,
                        gitLabConfig.serverUrl() + "/" + workspace.getAccountLogin(),
                        null,
                        "public",
                        null));
        when(response.field("group.id").getValue()).thenReturn("gid://gitlab/Group/42");
        when(response.field("group.projects.count").getValue()).thenReturn(1);
        when(response.field("group.projects.nodes").toEntityList(GitLabProjectResponse.class))
                .thenReturn(List.of(projectMetadata(visibility)));
        when(response.field("group.projects.pageInfo").toEntity(GitLabPageInfo.class))
                .thenReturn(new GitLabPageInfo(false, null));
        return response;
    }

    private GitLabProjectResponse projectMetadata(String visibility) {
        return new GitLabProjectResponse(
                "gid://gitlab/Project/" + first.getNativeId(),
                first.getPathWithNamespace(),
                Objects.requireNonNull(first.getName()),
                first.getWebUrl(),
                null,
                visibility,
                false,
                null,
                null,
                null,
                null);
    }

    private ActiveConnections activeDiscoveryConfig() {
        ActiveConnections config = mock(ActiveConnections.class, CALLS_REAL_METHODS);
        when(config.findActive(workspace.getId(), connection.getId()))
                .thenReturn(Optional.of(withAccountPath(
                        withGrant(
                                gitLab(connection.getId(), gitLabConfig.gitlabGroupId(), gitLabConfig.serverUrl()),
                                connection.fencingToken()),
                        Objects.requireNonNull(workspace.getAccountLogin()))));
        when(connectionStatus.hasToken(workspace.getId(), connection.getId())).thenReturn(true);
        return config;
    }

    private ConnectedProject monitor(Project repository) {
        return connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        repository.getPathWithNamespace())
                .orElseThrow();
    }

    private Instant phaseTimestamp(ConnectedProject monitor, SyncTargetProvider.SyncType phase) {
        return switch (phase) {
            case LABELS -> monitor.getLabelsSyncedAt();
            case MILESTONES -> monitor.getMilestonesSyncedAt();
            case COLLABORATORS -> monitor.getCollaboratorsSyncedAt();
            default -> throw new IllegalArgumentException("Not a secondary phase watermark: " + phase);
        };
    }

    /**
     * The first read over issues, merge requests, teams and the sync services this test set. A {@code mock}
     * discovery configuration keeps discovery outside this controlled-loop proof. Each project's metadata answers from
     * its stored row.
     */
    private GitLabInitializationService initializationWith(
            SyncTargetProvider targets, ActiveConnections discoveryConfig) {
        projects = mock(GitLabProjectSyncService.class);
        for (Project repository : List.of(first, second)) {
            var metadata = new GitLabProjectResponse(
                    "gid://gitlab/Project/" + repository.getNativeId(),
                    repository.getPathWithNamespace(),
                    Objects.requireNonNull(repository.getName()),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
            when(projects.fetchProjectById(anyLong(), eq(repository.getNativeId())))
                    .thenReturn(Optional.of(metadata));
            when(projects.persistProject(eq(metadata), anyLong(), any()))
                    .thenAnswer(invocation -> storedProjects.findById(repository.getId()));
        }
        var repositorySync = new GitLabRepositorySync(
                targets,
                storedProjects,
                connectedProjects,
                mock(GitLabGraphQlClientProvider.class),
                repositorySources,
                projects,
                projectAdmission,
                progress,
                labelSync,
                milestoneSync,
                issues,
                mergeRequests,
                memberSync,
                null,
                null,
                null,
                subIssueSync,
                null);
        var sweep = mock(GitLabDeletionSweepService.class);
        when(sweep.sweepScope(anyLong(), any()))
                .thenReturn(new GitLabDeletionSweepService.SweepOutcome(0, 0, 0, false, 0));
        scopeSync = new GitLabScopeSync(
                targets,
                syncContextProvider,
                sweep,
                organizationLinkService,
                repositoryMonitors,
                workspaceLookup,
                repositorySync,
                groupSync,
                teams,
                null,
                selectedMembers);
        var beans = new StaticListableBeanFactory();
        beans.addBean("scope", scopeSync);
        return new GitLabInitializationService(
                workspaceLookup,
                groupSync,
                beans.getBeanProvider(GitLabScopeSync.class),
                discoveryConfig,
                connectionStatus,
                organizationLinkService,
                repositoryMonitors);
    }

    private void runInitial() {
        new StoredSyncJob(requests, jobService, transactions)
                .run(initialRequest(), handle -> initialization.syncNewConnection(workspace.getId(), handle));
    }

    private Project monitoredRepository(String name, long nativeId) {
        Project repository = new Project();
        repository.setNativeId(nativeId);
        repository.setServerId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        repository.setName(name.substring(name.lastIndexOf('/') + 1));
        repository.setPathWithNamespace(name);
        repository.setWebUrl("https://gitlab.com/" + name);
        repository.setVisibility(ProjectVisibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = storedProjects.saveAndFlush(repository);
        follow(repository);
        return repository;
    }

    private void follow(Project repository) {
        ConnectedProject monitor = new ConnectedProject();
        monitor.setWorkspaceId(workspace.getId());
        monitor.setConnectionId(WorkspaceTestFixtures.sourceId(workspace.getId()));
        monitor.setServerId(repository.getServerId());
        monitor.setNativeId(repository.getNativeId());
        monitor.setPathWithNamespace(repository.getPathWithNamespace());
        connectedProjects.saveAndFlush(monitor);
    }

    private void requestCancellation() {
        SyncJob active = jobRepository
                .findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        workspace.getId(), connection.getId(), SyncJobStatus.ACTIVE)
                .orElseThrow();
        jobService.requestCancel(workspace.getId(), Objects.requireNonNull(active.getId()));
    }

    private SyncJob lastJob() {
        return jobRepository
                .findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
                        workspace.getId(), connection.getId(), SyncJobStatus.TERMINAL)
                .orElseThrow();
    }

    private void assertSuccessfulJob() {
        SyncJob job = lastJob();
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(job.getErrorSummary()).isNull();
        assertThat(statusService
                        .getStatus(workspace.getId(), connection.getId())
                        .lastSuccessfulSyncAt())
                .isEqualTo(job.getFinishedAt())
                .isAfter(priorSuccessfulAt);
    }

    private void assertRepositoryCompleted(Project repository) {
        assertThat(storedProjects.findById(repository.getId()).orElseThrow().getLastSyncAt())
                .isNotNull();
        ConnectedProject monitor = connectedProjects.findAllByWorkspaceId(workspace.getId()).stream()
                .filter(candidate -> candidate.getPathWithNamespace().equals(repository.getPathWithNamespace()))
                .findFirst()
                .orElseThrow();
        assertThat(monitor.getIssuesSyncedAt()).isNotNull();
        assertThat(monitor.getMergeRequestsSyncedAt()).isNotNull();
        assertThat(monitor.getRepositorySyncedAt()).isNotNull();
        assertThat(monitor.getSyncErrorSummary()).isNull();
    }

    private void assertRepositoryUnchanged(Project repository) {
        assertThat(storedProjects.findById(repository.getId()).orElseThrow().getLastSyncAt())
                .isNull();
        ConnectedProject monitor = connectedProjects.findAllByWorkspaceId(workspace.getId()).stream()
                .filter(candidate -> candidate.getPathWithNamespace().equals(repository.getPathWithNamespace()))
                .findFirst()
                .orElseThrow();
        assertThat(monitor.getIssuesSyncedAt()).isNull();
        assertThat(monitor.getMergeRequestsSyncedAt()).isNull();
        assertThat(monitor.getRepositorySyncedAt()).isNull();
        assertThat(monitor.getSyncErrorSummary()).isNull();
    }

    @Override
    public long serviceWorkspaceId() {
        return workspace.getId();
    }

    private <T> T inWorkspace(Supplier<T> work) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace.getId()).call(work::get));
    }

    private void inWorkspace(Runnable work) {
        fixtureSql
                .first()
                .bind()
                .run(() -> OrganizationJobs.workspace(workspace.getId()).run(work));
    }

    /** The schedule has no caller, so only the statements around it name the workspace. */
    @Nested
    class WithoutACaller {
        @UnboundEntryPoint
        @Test
        void shouldContinueTheSameGitLabJobAtItsCursorAfterAPause() {
            groupSync = groups;
            initialization = initializationWith(syncTargetProvider, activeDiscoveryConfig());
            var firstServer = new SyncJobService(jobRepository, runs, connections, requests, transactions);
            var windows = new ArrayList<RecentWindow>();
            doAnswer(call -> {
                        RecentWindow window = call.getArgument(3);
                        if (window == null) {
                            firstServer.stop();
                            return new RecentSyncResult(SyncResult.abortedError(1), "continue-here");
                        }
                        windows.add(window);
                        return new RecentSyncResult(SyncResult.completed(1), null);
                    })
                    .when(issues)
                    .syncIssues(
                            anyLong(),
                            argThat(repo -> repo != null && first.getId().equals(repo.getId())),
                            any(),
                            any(),
                            any());

            long jobId = inWorkspace(() -> {
                var job = server(firstServer).request(initialRequest(), null).orElseThrow();
                long id = Objects.requireNonNull(job.getId());
                assertThat(jobRepository.findById(id).orElseThrow().getStatus()).isEqualTo(SyncJobStatus.PENDING);
                assertThat(monitor(first).getIssueRecentCursor()).isEqualTo("continue-here");
                lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
                return id;
            });
            var next = server(jobService);
            next.tick();
            assertThat(windows).isEmpty();
            inWorkspace(() -> lifecycle.resumeWorkspace(workspace.getWorkspaceSlug()));
            next.tick();

            verify(groups).syncGroupProjects(workspace.getId(), workspace.getAccountLogin(), gitLabConfig.serverUrl());
            assertThat(windows).extracting(RecentWindow::resumeCursor).containsExactly("continue-here");
            inWorkspace(() -> {
                assertThat(monitor(first).getIssueRecentCursor()).isNull();
                assertThat(jobRepository.findById(jobId).orElseThrow().getStatus())
                        .isEqualTo(SyncJobStatus.SUCCEEDED);
            });
        }

        @UnboundEntryPoint
        @Test
        void shouldResumeSubIssuesWithoutReadingIssuesAgainWhenTheServerStopsAfterTheProjectRead() {
            inWorkspace(() -> connectedProjects.delete(monitor(second)));
            var previous = new SyncJobService(jobRepository, runs, connections, requests, transactions);
            var subIssues = mock(GitLabSubIssueSyncService.class);
            when(subIssues.syncSubIssuesForRepository(anyLong(), eq(first), any()))
                    .thenAnswer(call -> {
                        previous.stop();
                        Thread.currentThread().interrupt();
                        return SyncResult.abortedError(0);
                    })
                    .thenReturn(SyncResult.completed(1));
            subIssueSync = subIssues;
            initialization = initializationWith(syncTargetProvider, discoveryConfig);

            var job = inWorkspace(() -> {
                var started = startNewProjectRead(previous);
                assertThat(started.getStatus()).isEqualTo(SyncJobStatus.PENDING);
                assertThat(monitor(first).getRepositorySyncedAt()).isNotNull();
                assertThat(runner().sourcesWait(new Receiver(workspace.getId(), connection.getId())))
                        .isFalse();
                return started;
            });

            server(jobService).tick();

            inWorkspace(() -> {
                assertThat(lastJob().getId()).isEqualTo(job.getId());
                assertSuccessfulJob();
            });
            verify(subIssues, times(2)).syncSubIssuesForRepository(anyLong(), eq(first), any());
            assertThat(processedRepositories).containsExactly(first.getId());
        }

        @UnboundEntryPoint
        @Test
        void shouldFinishANewProjectWhenThePreviousServerStoppedAfterBothItemReads() {
            inWorkspace(() -> connectedProjects.delete(monitor(second)));
            var previous = new SyncJobService(jobRepository, runs, connections, requests, transactions);
            var members = mock(ProjectMemberSync.class);
            when(members.sync(anyLong(), any(), any()))
                    .thenAnswer(call -> {
                        previous.stop();
                        Thread.currentThread().interrupt();
                        return SyncResult.abortedError(0);
                    })
                    .thenReturn(SyncResult.completed(1));
            memberSync = members;
            initialization = initializationWith(syncTargetProvider, discoveryConfig);

            var job = inWorkspace(() -> {
                var started = startNewProjectRead(previous);
                assertThat(started.getStatus()).isEqualTo(SyncJobStatus.PENDING);
                var partial = monitor(first);
                assertThat(partial.getIssuesSyncedAt()).isNotNull();
                assertThat(partial.getMergeRequestsSyncedAt()).isNotNull();
                assertThat(partial.getRepositorySyncedAt()).isNull();
                assertThat(runner().sourcesWait(new Receiver(workspace.getId(), connection.getId())))
                        .isFalse();
                return started;
            });

            server(jobService).tick();

            inWorkspace(() -> {
                assertThat(lastJob().getId()).isEqualTo(job.getId());
                assertSuccessfulJob();
                assertRepositoryCompleted(first);
            });
            verify(members, times(2)).sync(anyLong(), any(), any());
        }

        @UnboundEntryPoint
        @Test
        void shouldReadOnlyTheProjectAddedDuringTheJobRightAfterIt() {
            inWorkspace(() -> {
                connectedProjects.delete(monitor(second));
                var server = server(jobService);
                doAnswer(call -> {
                            Project repository = call.getArgument(1);
                            processedRepositories.add(repository.getId());
                            if (processedRepositories.size() == 1) {
                                follow(second);
                                server.onSourceAdded(new SyncRuns.SourceAdded(
                                        workspace.getId(), connection.getId(), IntegrationKind.GITLAB));
                            }
                            return new RecentSyncResult(SyncResult.completed(1), null);
                        })
                        .when(issues)
                        .syncIssues(anyLong(), any(Project.class), any(), any(), any());

                var initial = server.request(initialRequest(), null).orElseThrow();

                assertThat(processedRepositories).containsExactly(first.getId(), second.getId());
                assertRepositoryCompleted(first);
                assertRepositoryCompleted(second);
                var next = lastJob();
                assertThat(next.getId()).isNotEqualTo(initial.getId());
                assertThat(next.getTrigger()).isEqualTo(SyncJobTrigger.SYSTEM);
                assertThat(next.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);

                var newerMergeRequestMark = monitor(first);
                Instant issueMark = Objects.requireNonNull(newerMergeRequestMark.getIssuesSyncedAt())
                        .minusSeconds(10);
                newerMergeRequestMark.setIssuesSyncedAt(issueMark);
                newerMergeRequestMark.setRepositorySyncedAt(issueMark);
                connectedProjects.saveAndFlush(newerMergeRequestMark);
                var olderMonitor = monitor(second);
                jdbc.update(
                        "UPDATE gitlab.connected_project SET repository_synced_at = NULL WHERE id = ?",
                        olderMonitor.getId());

                long workspaceId = workspace.getId();
                long connectionId = connection.getId();
                assertThat(recentReads.waitingRepositories(workspaceId, connectionId, IntegrationKind.GITLAB, null))
                        .extracting(SyncTargetProvider.SyncTarget::id)
                        .containsExactlyInAnyOrder(newerMergeRequestMark.getId(), olderMonitor.getId());
                assertThat(runner().sourcesWait(new Receiver(workspaceId, connectionId)))
                        .isFalse();
            });
        }

        @UnboundEntryPoint
        @Test
        void shouldCatchUpOnceAfterTheServerMissedTwoDailyGitLabReads() {
            groupSync = groups;
            initialization = initializationWith(syncTargetProvider, activeDiscoveryConfig());
            inWorkspace(() -> jdbc.update("""
                UPDATE sync_job
                   SET created_at = now() - interval '49 hours', finished_at = now() - interval '49 hours'
                 WHERE workspace_id = ? AND connection_id = ?
                """, workspace.getId(), connection.getId()));

            var next = server(jobService);
            next.tick();
            next.tick();

            assertThat(processedRepositories).containsExactly(first.getId(), second.getId());
            verify(groups).syncGroupProjects(workspace.getId(), workspace.getAccountLogin(), gitLabConfig.serverUrl());
            inWorkspace(() -> {
                assertThat(lastJob().getTrigger()).isEqualTo(SyncJobTrigger.SCHEDULED);
                assertThat(lastJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
            });
        }

        @UnboundEntryPoint
        @Test
        void shouldLeaveAPendingGitLabJobCancelledWhenTheConnectionEnds() {
            var job = inWorkspace(() -> {
                var pending = requests.request(initialRequest(), null).orElseThrow();
                ConnectionFixtures.end(connectionLifecycle, connection);
                return pending;
            });
            server(jobService).tick();
            assertThat(processedRepositories).isEmpty();
            inWorkspace(() -> assertThat(
                            jobRepository.findById(job.getId()).orElseThrow().getStatus())
                    .isEqualTo(SyncJobStatus.CANCELLED));
        }
    }
}
