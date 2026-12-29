package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpClientGrantRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateNonceStore;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabTokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackRetentionSweeper;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.DatabaseTestUtils;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles.LateFailingWorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventRepository;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.activity.ConnectionActivityRepository;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeBlockedException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Import(GitLabSetupAnswers.Configuration.class)
class WorkspacePurgeIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final List<String> HISTORY_STORES = List.of(
            "connection_audit",
            "sync_job",
            "connection_activity",
            "activity_automation",
            "workspace_team_settings",
            "workspace_team_repository_settings",
            "workspace_team_label_filter",
            "slack_channel_consent_event",
            "work_copy_generation",
            "review_feedback",
            "mcp_client_grant",
            "agent_action",
            "review_occasion",
            "item_event",
            "item");

    @MockitoSpyBean
    private GitLabTokenCheck fixtureGitLabGroups;

    /** GitLab has the group under the path that the request names. */
    private static Answer confirmedGroup(InvocationOnMock call) {
        Question question = call.getArgument(0);
        String path = Objects.requireNonNullElse(question.accountName(), "my-group");
        return new Answer.Confirmed(
                new GitLabConfig(question.serverUrl(), 42L, null),
                new TokenCheck.Account(path, AccountType.ORG),
                List.of());
    }

    @BeforeEach
    void confirmFixtureGroup() {
        doAnswer(WorkspacePurgeIntegrationTest::confirmedGroup)
                .when(fixtureGitLabGroups)
                .check(any());
    }

    @Autowired
    private WorkspaceSyncStates syncStates;

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @Autowired
    private LateFailingWorkspacePurgeContributor lateFailingContributor;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycleService;

    @Autowired
    private ActiveGitLabStops gitLabStops;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private ActiveConnections sourceConnections;

    @Autowired
    private RepositoryMonitorCommands repositoryMonitors;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Autowired
    private WorkspaceSlugHistoryRepository workspaceSlugHistoryRepository;

    @Autowired
    private ActivityEventRepository activityEventRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private ConversationEntryService conversationEntries;

    @Autowired
    private ConversationEntryRepository conversationEntryRepository;

    @Autowired
    private SlackMessageRepository slackMessageRepository;

    @Autowired
    private SlackThreadRepository slackThreadRepository;

    @Autowired
    private SlackMonitoredChannelRepository slackMonitoredChannelRepository;

    @Autowired
    private SlackParticipantConsentRepository slackParticipantConsentRepository;

    @Autowired
    private SlackRetentionSweeper slackRetentionSweeper;

    @Autowired
    private ResultRepository practiceResultRepository;

    @Autowired
    private FeedbackRepository feedbackRepository;

    @Autowired
    private FeedbackCopyRepository feedbackCopyRepository;

    @Autowired
    private ReviewJobRepository agentJobRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private SyncJobRepository syncJobRepository;

    @Autowired
    private ConnectionActivityRepository connectionActivity;

    @Autowired
    private ConnectionLocks connectionLocks;

    @Autowired
    private McpClientGrantRepository grants;

    @Autowired
    private OAuthStateNonceStore nonces;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private Workspace createGitLabWorkspaceWithData(String slug) {
        User owner = persistUser(slug + "-owner");
        Workspace workspace = createPatWorkspace(
                new CreateWorkspaceRequestDTO(
                        slug,
                        "Purge Test " + slug,
                        slug + "-group",
                        null,
                        IntegrationKind.GITLAB,
                        "glpat-purge-" + slug,
                        null,
                        null,
                        null),
                owner);

        // Add a monitored repository (saved directly — purge reloads workspace with EAGER fetch)
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNativeId(1L);
        monitor.setNameWithOwner(slug + "-group/my-repo");
        monitor.setWorkspaceId(workspace.getId());
        monitor.setConnectionId(WorkspaceTestFixtures.sourceId(workspace.getId()));
        repositoryToMonitorRepository.save(monitor);

        // Add slug history entry
        WorkspaceSlugHistory slugHistory = new WorkspaceSlugHistory();
        slugHistory.setWorkspace(workspace);
        slugHistory.setOldSlug("old-" + slug);
        slugHistory.setNewSlug(slug);
        slugHistory.setChangedAt(Instant.now());
        workspaceSlugHistoryRepository.save(slugHistory);

        // Add an activity event
        activityEventRepository.insertIfAbsent(
                UUID.randomUUID(),
                "test:1:" + System.currentTimeMillis(),
                ActivityEventType.REVIEW_COMMENTED.name(),
                Instant.now(),
                owner.getId(),
                workspace.getId(),
                null,
                "pull_request",
                1L);

        // Link organization
        IdentityProvider provider = ensureGitLabProvider();
        Organization org = new Organization();
        org.setNativeId(workspace.getId());
        org.setProviderId(Objects.requireNonNull(provider.getId()));
        org.setLogin(slug + "-group");
        org.setName("Test Org " + slug);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org = organizationRepository.save(org);
        workspace = workspaceRepository.save(workspace);
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());

        // Ensure OWNER membership for the "admin" test user (for HTTP endpoint tests)
        ensureOwnerMembership(workspace);

        return workspace;
    }

    @Test
    void shouldRemoveOnlyThePurgedWorkspacesHistoryAndPendingActions() {
        Workspace removed = createGitLabWorkspaceWithData("remove-history");
        Workspace kept = createBareWorkspace("keep-history");
        long accountId = Objects.requireNonNull(persistAccount("Grant owner").getId());
        long connectionId = seedHistory(removed, accountId);
        seedHistory(kept, accountId);
        UUID instanceAction = queueEmail(null, accountId);
        long ws = removed.getId();
        // A sign-in stores no connection until Slack confirms it, so the guard needs a connection of its own.
        Connection slack = new Connection(ws, IntegrationKind.SLACK, new SlackConfig("T-PURGED", null, null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        connectionRepository.saveAndFlush(slack);
        seedRemovalRecords(ws, connectionId);
        String nonce = UUID.randomUUID().toString().replace("-", "");
        Instant issued = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var binding = new ConnectAttempt(ws, IntegrationKind.SLACK, issued, accountId);
        nonces.issue(nonce, ws, IntegrationKind.SLACK, issued, accountId);
        nonces.issue("kept-" + kept.getId(), kept.getId(), IntegrationKind.SLACK, issued, accountId);
        assertThat(nonces.boundAttempt(nonce, binding).workspaceId()).isEqualTo(ws);
        jdbcTemplate.update("""
                INSERT INTO provider_credential_pause(workspace_id, connection_id, credentials_generation, paused_until)
                SELECT workspace_id, id, credentials_generation, now() + interval '1 hour' FROM connection
                WHERE workspace_id = ? AND id = ?
                """, ws, connectionId);
        jdbcTemplate.update("""
                WITH pool AS (
                    INSERT INTO llm_call_pool(slug, display_name, dedicated, created_at, updated_at)
                    VALUES (?, 'Shared capacity', false, now(), now()) RETURNING id
                )
                INSERT INTO llm_call_permit(id, pool_id, worker_id, band, workspace_id, source_id,
                    attempt, state, acquired_at, renewed_at, granted_at, closed_at, requests, tokens)
                SELECT ?, id, 'worker', 'BATCH', ?, ?, 0, 'CLOSED', now(), now(), now(), now(), 1, 0 FROM pool
                """, "purge-" + UUID.randomUUID(), UUID.randomUUID(), ws, UUID.randomUUID());
        seedProductFeedback(ws, accountId);
        insertMessage(ws, "520.1", "520.1", Instant.now());
        seedAggregates(removed, "C1", "520.1");
        UUID session = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO client_session(id, account_id, client_kind, client_id, created_at, auth_time, session_expires_at)
                VALUES (?, ?, 'MCP_CLIENT', 'https://client.example/c.json', now(), now(), now() + interval '1 day')
                """, session, accountId);
        jdbcTemplate.update("UPDATE mcp_client_grant SET client_session_id = ? WHERE workspace_id = ?", session, ws);
        assertThat(grants.findActiveBySession(session)).isPresent();
        jdbcTemplate.update("""
                INSERT INTO auth_event(workspace_id, account_id, event_type, result)
                VALUES (?, ?, 'MCP_CLIENT_APPROVED', 'SUCCESS')
                """, ws, accountId);
        UUID share = UUID.randomUUID();
        UUID usage = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO support_share(id, account_id, recipient_account_id, workspace_id, turn_id, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, now(), now() + interval '1 day')
                """, share, accountId, persistAccount("Recipient").getId(), ws, UUID.randomUUID());
        jdbcTemplate.update("""
                INSERT INTO llm_usage_event(id, workspace_id, job_type, source_type, source_id, model_kind, started_at, occurred_at)
                VALUES (?, ?, 'PRACTICE_REVIEW', 'REVIEW_JOB', ?, 'CHAT', now(), now())
                """, usage, ws, UUID.randomUUID());
        Long audit = jdbcTemplate.queryForObject("""
                INSERT INTO config_audit_event(workspace_id, actor_kind, actor_account_id, entity_type, entity_id, action,
                    changed_keys, old_value, new_value, occurred_at, mcp_client_grant_id)
                SELECT workspace_id, 'USER', account_id, 'PRACTICE_REVIEW_SETTINGS', 'settings', 'UPDATED',
                    ARRAY['deliveryStatus'], '{}', '{}', now(), id FROM mcp_client_grant WHERE workspace_id = ?
                RETURNING id
                """, Long.class, ws);
        assertThat(storesWithHistory(ws)).containsExactlyElementsOf(HISTORY_STORES);
        assertThat(storesWithHistory(kept.getId())).containsExactlyElementsOf(HISTORY_STORES);

        workspaceLifecycleService.purgeWorkspace(removed.getWorkspaceSlug());

        assertThat(storesWithHistory(ws)).isEmpty();
        assertThat(nonces.tryConsume(nonce, binding)).isFalse();
        assertThatThrownBy(() -> nonces.issue(nonce, ws, IntegrationKind.SLACK, issued, accountId))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(nonces.tryConsume(
                        "kept-" + kept.getId(),
                        new ConnectAttempt(kept.getId(), IntegrationKind.SLACK, issued, accountId)))
                .isTrue();
        // Both the MCP request guard and a session refresh require this lookup to succeed.
        assertThat(grants.findActiveBySession(session)).isEmpty();
        // The owner can also see tables that the application can only read through a function.
        // The personal-data map gives the retention reason for each exception.
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var remaining = DatabaseTestUtils.workspaceTables(owner).stream()
                .filter(table -> Boolean.TRUE.equals(owner.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM " + table + " WHERE workspace_id = ?)", Boolean.class, ws)))
                .toList();
        assertThat(remaining)
                .containsExactlyInAnyOrder(
                        "connection", // The connection links a pending removal at a provider to its workspace.
                        "provider_resource_operation_owner", // A provider resource still needs confirmation.
                        "provider_credential_pause", // A deadline for an inactive credential generation has no effect.
                        "auth_event", // Security history has its own retention period.
                        "config_audit_event", // The audit keeps the change without the grant.
                        "llm_call_permit", // A closed call still counts against its pool's rate limit.
                        "llm_usage_event", // The instance keeps its usage totals.
                        "person_data_reply_deletion", // An erasure must still account for the external reply.
                        "person_data_external_removal", // The same applies to a mentor post.
                        "review_settings", // The scope modes stay with the workspace and name no person.
                        "feedback_settings", // It stays with the row of the workspace and names no person.
                        "practice_settings", // It stays with the row of the workspace and names no person.
                        "restore_target_read", // A restore records which provider targets it checked.
                        "support_share"); // The recipient record stays until the share expires.
        assertThat(storesWithHistory(kept.getId())).containsExactlyElementsOf(HISTORY_STORES);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT bool_and(state = 'DISCONNECTED') FROM connection WHERE workspace_id = ?",
                        Boolean.class,
                        ws))
                .as("no former binding can be used")
                .isTrue();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT mcp_client_grant_id IS NULL FROM config_audit_event WHERE workspace_id = ? AND id = ?",
                        Boolean.class,
                        ws,
                        audit))
                .isTrue();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM llm_usage_event WHERE workspace_id = ? AND id = ?", UUID.class, ws, usage))
                .containsExactly(usage);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM support_share WHERE workspace_id = ? AND id = ?", UUID.class, ws, share))
                .containsExactly(share);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM agent_action WHERE id = ? AND workspace_id IS NULL",
                        UUID.class,
                        instanceAction))
                .containsExactly(instanceAction);
        // A webhook already in flight can still have this connection in its cache.
        Boolean writable = new TransactionTemplate(transactionManager)
                .execute(status -> connectionLocks.shareActive(ws, connectionId));
        assertThat(writable).isFalse();
        assertThat(connectionActivity.existsById(connectionId)).isFalse();
    }

    /**
     * The purge keeps the row of the workspace, so no foreign key removes these rows. A restore of an earlier backup
     * brings the workspace and the rows back, and erasure recovery purges it again.
     */
    @Test
    void shouldRemoveTheStopsAndTheSyncStateOfOnlyThePurgedWorkspaceAndRemoveThemAgainAfterARestore() {
        Workspace removed = createGitLabWorkspaceWithData("purge-stops");
        Workspace kept = createGitLabWorkspaceWithData("keep-stops");
        for (var workspace : List.of(removed, kept)) {
            assertThat(gitLabStops.stop(workspace.getId(), 7001L, UUID.randomUUID()))
                    .isTrue();
            WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.SELECTED);
        }

        workspaceLifecycleService.purgeWorkspace(removed.getWorkspaceSlug());

        var owner = PostgreSQLTestContainer.ownerJdbc();
        assertThat(stoppedBy(owner, removed)).isEmpty();
        assertThat(stoppedBy(owner, kept)).containsExactly(7001L);
        assertThat(WorkspaceTestFixtures.selectionOf(removed.getId())).isNull();
        assertThat(WorkspaceTestFixtures.selectionOf(kept.getId())).isEqualTo(RepositorySelection.SELECTED);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // A restore writes the rows of the backup without the trigger that keeps a purged workspace purged.
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", removed.getId());
        });
        owner.update(
                "INSERT INTO stopped_repository (workspace_id, connection_id, provider_id, native_id) VALUES (?, ?, ?, 7001)",
                removed.getId(),
                WorkspaceTestFixtures.sourceId(removed.getId()),
                ensureGitLabProvider().getId());
        WorkspaceTestFixtures.selectRepositories(removed, RepositorySelection.SELECTED);
        assertThat(workspaceLifecycleService.purgeAgain(removed.getId())).isTrue();

        assertThat(stoppedBy(owner, removed)).isEmpty();
        assertThat(stoppedBy(owner, kept)).containsExactly(7001L);
        assertThat(WorkspaceTestFixtures.selectionOf(removed.getId())).isNull();
    }

    @Test
    void shouldStoreNoSyncTimeWhenTheSyncEndsDuringThePurge() {
        Workspace workspace = createGitLabWorkspaceWithData("purge-then-sync-time");
        long workspaceId = workspace.getId();
        var syncWaits = meetings.meet(
                Tx.stopping(
                        () -> workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug()),
                        "delete from workspace_sync_state wss1_0 where"),
                Tx.running(() -> {
                    syncStates.recordSynced(workspaceId, WorkspaceSyncStates.Part.TEAMS, Instant.now());
                    return true;
                }));

        assertThat(syncWaits.secondWaited()).isTrue();
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT workspace_id FROM workspace_sync_state WHERE workspace_id = ?",
                                Long.class,
                                workspaceId))
                .isEmpty();
    }

    @Test
    void shouldLeaveNoStopWhenAPurgeAndAStopMeet() {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        Workspace stoppedFirst = createGitLabWorkspaceWithData("stop-then-purge");
        var purgeWaits = meetings.meet(
                Tx.stopping(() -> stopProject(stoppedFirst), "INSERT INTO stopped_repository"),
                Tx.running(() -> workspaceLifecycleService.purgeWorkspace(stoppedFirst.getWorkspaceSlug())));

        assertThat(purgeWaits.secondWaited()).isTrue();
        assertThat(purgeWaits.first()).isTrue();
        assertThat(stoppedBy(owner, stoppedFirst)).isEmpty();

        // The purge has already deleted the stops, so a stop that did not wait would stay.
        Workspace purgedFirst = createGitLabWorkspaceWithData("purge-then-stop");
        var stopWaits = meetings.meet(
                Tx.stopping(
                        () -> workspaceLifecycleService.purgeWorkspace(purgedFirst.getWorkspaceSlug()),
                        "delete from stopped_repository sr1_0 where"),
                Tx.running(() -> stopProject(purgedFirst)));

        assertThat(stopWaits.secondWaited()).isTrue();
        assertThat(stopWaits.second()).isFalse();
        assertThat(stoppedBy(owner, purgedFirst)).isEmpty();
    }

    @Test
    void shouldLeaveNoFollowedRepositoryWhenAPurgeAndASyncMeet() {
        Workspace syncedFirst = createGitLabWorkspaceWithData("sync-then-purge");
        var purgeWaits = meetings.meet(
                Tx.stopping(() -> followAsASyncDoes(syncedFirst), "insert into repository_to_monitor"),
                Tx.running(() -> workspaceLifecycleService.purgeWorkspace(syncedFirst.getWorkspaceSlug())));

        assertThat(purgeWaits.secondWaited()).isTrue();
        assertThat(purgeWaits.first()).isTrue();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(syncedFirst.getId()))
                .isEmpty();

        Workspace purgedFirst = createGitLabWorkspaceWithData("purge-then-sync");
        var syncWaits = meetings.meet(
                Tx.stopping(
                        () -> workspaceLifecycleService.purgeWorkspace(purgedFirst.getWorkspaceSlug()),
                        "delete from stopped_repository sr1_0 where"),
                Tx.running(() -> followAsASyncDoes(purgedFirst)));

        // A sync does not wait for a purge that holds the workspace. It gives up and follows nothing.
        assertThat(syncWaits.secondWaited()).isFalse();
        assertThat(syncWaits.second()).isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(purgedFirst.getId()))
                .isEmpty();
    }

    private boolean stopProject(Workspace workspace) {
        return gitLabStops.stop(workspace.getId(), 7001L, UUID.randomUUID());
    }

    /** Discovery shares the connection, reads what is stopped, and follows a project that is new. */
    private boolean followAsASyncDoes(Workspace workspace) {
        long workspaceId = workspace.getId();
        return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> {
            var source = sourceConnections.findActive(workspaceId, IntegrationKind.GITLAB);
            if (source.isEmpty()
                    || !connectionLocks.tryShare(workspaceId, source.get().fencingToken())) return false;
            assertThat(gitLabStops.find(workspaceId).orElseThrow().excludes(7002L))
                    .isFalse();
            repositoryMonitors.add(
                    workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), "my-group/new-project", 7002L);
            return true;
        }));
    }

    private static List<@Nullable Long> stoppedBy(JdbcTemplate owner, Workspace workspace) {
        return owner.queryForList(
                "SELECT native_id FROM stopped_repository WHERE workspace_id = ?", Long.class, workspace.getId());
    }

    private void insertMessage(Long workspaceId, String slackTs, String slackThreadTs, Instant ingestedAt) {
        jdbcTemplate.update(
                "INSERT INTO slack_message (workspace_id, slack_team_id, slack_channel_id,"
                        + " slack_ts, slack_thread_ts, ingested_at) VALUES (?, ?, ?, ?, ?, ?)",
                workspaceId,
                "T1",
                "C1",
                slackTs,
                slackThreadTs,
                Timestamp.from(ingestedAt));
    }

    /** Seed one row into each of the three non-message Slack tables for the workspace. */
    private void seedAggregates(Workspace workspace, String channelId, String threadTs) {
        Long workspaceId = workspace.getId();
        SlackThread thread = new SlackThread();
        thread.setWorkspaceId(workspaceId);
        thread.setSlackChannelId(channelId);
        thread.setSlackThreadTs(threadTs);
        slackThreadRepository.save(thread);

        SlackMonitoredChannel channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setSlackTeamId("T1");
        channel.setSlackChannelId(channelId);
        channel.setConsentState(SlackMonitoredChannel.ConsentState.PENDING);
        slackMonitoredChannelRepository.save(channel);

        User owner = persistUser(channelId + "-conversation-owner");
        Conversation dm = conversations.findOrCreateMain(workspaceId, accountId(owner));
        conversations.bindSlackIdentity(workspaceId, dm.getId(), "T1", "U1", "D" + channelId);

        slackParticipantConsentRepository.decide(workspaceId, "U1", true, Instant.now());
    }

    private UUID seedProductFeedback(long workspaceId, long accountId) {
        UUID feedback = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO product_feedback (id, account_id, workspace_id, kind, message,"
                        + " app_version, created_at, submission_minute) VALUES (?, ?, ?,"
                        + " 'FEEDBACK', 'From the purged workspace', 'test', now(), now())",
                feedback,
                accountId,
                workspaceId);
        return feedback;
    }

    private void seedRemovalRecords(long workspaceId, long connectionId) {
        UUID repair = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO provider_resource_operation(id, identity_hash, kind, origin, resource_type, parent_id,
                    resource_id, state, created_at, updated_at, next_attempt_at, version, attempt_epoch, removal_attempts)
                VALUES (?, ?, 'GITLAB', 'https://gitlab.example', 'GROUP_HOOK', '77', '42',
                    'CONFIRMATION_REQUIRED', now(), now(), now(), 0, 0, 1)
                """, repair, repair.toString().replace("-", "").repeat(2));
        jdbcTemplate.update("""
                INSERT INTO provider_resource_operation_owner(workspace_id, connection_id, operation_id,
                    credentials_generation, lifecycle_generation, connection_version)
                VALUES (?, ?, ?, 0, 0, 0)
                """, workspaceId, connectionId, repair);
        UUID request = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO person_data_request(id, state, counts_json, completed_json, created_at, expires_at, version)
                VALUES (?, 'ERASING', '{}', '{}', now(), now() + interval '1 day', 0)
                """, request);
        jdbcTemplate.update("""
                INSERT INTO person_data_reply_deletion(id, workspace_id, request_id, locator, created_at)
                VALUES (?, ?, ?, 'reply', now())
                """, UUID.randomUUID(), workspaceId, request);
        jdbcTemplate.update("""
                INSERT INTO person_data_external_removal(id, workspace_id, request_id, locator, created_at,
                    enqueued_at, store, removal_id)
                VALUES (?, ?, ?, 'post', now(), now(), 'mentor_effect', ?)
                """, UUID.randomUUID(), workspaceId, request, UUID.randomUUID());
        jdbcTemplate.update("""
                INSERT INTO restore_target_read(workspace_id, provider_target, barrier_held_since, read_at)
                VALUES (?, 'gitlab:77!42', now(), now())
                """, workspaceId);
    }

    private long seedHistory(Workspace workspace, long accountId) {
        long ws = workspace.getId();
        var connection = connectionRepository.findByWorkspaceId(ws).getFirst();
        var job = new SyncJob(
                workspace.getId(),
                connection.getId(),
                connection.getKind(),
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                accountId);
        job.setStatus(SyncJobStatus.SUCCEEDED);
        syncJobRepository.saveAndFlush(job);
        recordActivity(ws, connection.getId());
        seedActivitySettings(ws);
        jdbcTemplate.update("""
                INSERT INTO slack_channel_consent_event(workspace_id, slack_channel_id, to_state, actor_account_id)
                VALUES (?, 'C1', 'ACTIVE', ?)
                """, ws, accountId);
        jdbcTemplate.update("""
                INSERT INTO work_copy_generation(workspace_id, copy_lane, account_id, last_generation)
                VALUES (?, 'copy', ?, 1)
                """, ws, accountId);
        jdbcTemplate.update("""
                INSERT INTO mcp_client_grant(id, workspace_id, account_id, client_id, client_name, redirect_uri,
                    resource, scopes, code_challenge, status, expires_at, created_at)
                VALUES (?, ?, ?, 'https://client.example/c.json', 'Client', 'http://127.0.0.1/callback',
                    'https://service.example/mcp', 'practices:read', 'challenge', 'ACTIVE', now() + interval '1 hour', now())
                """, UUID.randomUUID(), ws, accountId);
        queueEmail(ws, accountId);
        var work = modelFixtures.work(workspace, "history-" + ws, "chat.thread", 1L);
        // The item foreign key must permit removal of a child and its parent in the same statement.
        jdbcTemplate.update("""
                INSERT INTO item(workspace_id, kind, parent_id, path)
                VALUES (?, 'chat.message', ?, 'reply')
                """, ws, work.item().getId());
        var result = modelFixtures.resultWithProblem(work, accountId, "Review", "Problem");
        modelFixtures.feedback(result, FeedbackDestination.CONVERSATION, FeedbackState.READY, "Guidance");
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO review_feedback(id, workspace_id, review_id, audience, account_id, state)
                VALUES (gen_random_uuid(), ?, ?, 'PERSON', ?, 'FEEDBACK')
                """, ws, work.review().getId(), accountId);
        UUID event = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO item_event(id, workspace_id, item_id, name, item_version, occurred_at, found_by,
                    requested_by_id, evidence)
                VALUES (?, ?, ?, 'chat.thread.completed', 'v1', now(), 'REQUEST', ?, '{"text":"test"}')
                """, event, ws, work.item().getId(), accountId);
        OccasionHistory.decide(event, "STARTED", null, null);
        jdbcTemplate.update(
                "UPDATE review SET origin = 'EVENT', event_id = ? WHERE workspace_id = ? AND id = ?",
                event,
                ws,
                work.review().getId());
        return connection.getId();
    }

    private void seedActivitySettings(long workspaceId) {
        User user = persistUser("automation-" + workspaceId);
        jdbcTemplate.update(
                "INSERT INTO activity_automation(workspace_id, user_id) VALUES (?, ?)", workspaceId, user.getId());
        // Leave the team and repository outside the workspace mirror so their deletion cannot clear the settings.
        jdbcTemplate.update(
                """
                WITH t AS (
                    INSERT INTO team(provider_id, native_id, name, organization_missing_since)
                    VALUES (?, ?, 'team', now()) RETURNING id
                ), r AS (
                    INSERT INTO repository(provider_id, native_id, name_with_owner, is_archived, is_disabled, is_private)
                    VALUES (?, ?, ?, false, false, false) RETURNING id
                ), l AS (
                    INSERT INTO label(provider_id, native_id, repository_id, name)
                    SELECT ?, ?, r.id, 'label' FROM r RETURNING id
                ), hidden_team AS (
                    INSERT INTO workspace_team_settings(workspace_id, team_id, hidden)
                    SELECT ?, t.id, true FROM t
                ), hidden_repository AS (
                    INSERT INTO workspace_team_repository_settings(workspace_id, team_id, repository_id, hidden_from_contributions)
                    SELECT ?, t.id, r.id, true FROM t CROSS JOIN r
                )
                INSERT INTO workspace_team_label_filter(workspace_id, team_id, label_id)
                SELECT ?, t.id, l.id FROM t CROSS JOIN l
                """,
                user.getProviderId(),
                user.getNativeId(),
                user.getProviderId(),
                user.getNativeId(),
                "settings/repo-" + workspaceId,
                user.getProviderId(),
                user.getNativeId(),
                workspaceId,
                workspaceId,
                workspaceId);
    }

    private void recordActivity(long workspaceId, long connectionId) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        status -> connectionActivity.upsertActivity(connectionId, workspaceId, Instant.now(), "push"));
    }

    private UUID queueEmail(@Nullable Long workspaceId, long accountId) {
        UUID id = UUID.randomUUID();
        String key = "email:" + id;
        jdbcTemplate.update("""
                INSERT INTO agent_action(id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                    subject_account_id, max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                VALUES (?, ?, 'EMAIL', ?, ?, ?, 'ADMITTED', '{}', ?, 1, now() + interval '1 day', now(), now(), 'PRESENT', 'NOTHING')
                """, id, workspaceId, key, key, "v0:" + id, accountId);
        return id;
    }

    private static List<String> storesWithHistory(long workspaceId) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        return HISTORY_STORES.stream()
                .filter(table -> Boolean.TRUE.equals(owner.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM " + table + " WHERE workspace_id = ?)",
                        Boolean.class,
                        workspaceId)))
                .toList();
    }

    @Test
    void laterContributorFailureRollsBackLocalDataAndCredentialErasure() {
        Workspace workspace = createGitLabWorkspaceWithData("rollback-ws");
        Long workspaceId = workspace.getId();
        seedHistory(
                workspace,
                Objects.requireNonNull(persistAccount("Rollback owner").getId()));
        assertThat(storesWithHistory(workspaceId)).containsExactlyElementsOf(HISTORY_STORES);
        assertThat(activityEventRepository.countByWorkspaceId(workspaceId)).isPositive();

        lateFailingContributor.setFail(true);
        try {
            assertThatThrownBy(() -> workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("late purge failure");
        } finally {
            lateFailingContributor.setFail(false);
        }

        Workspace reloaded = workspaceRepository.findById(workspaceId).orElseThrow();
        assertThat(storesWithHistory(workspaceId)).containsExactlyElementsOf(HISTORY_STORES);
        assertThat(reloaded.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(activityEventRepository.countByWorkspaceId(workspaceId)).isPositive();
        assertThat(connectionRepository.findByWorkspaceId(workspaceId))
                .singleElement()
                .satisfies(connection -> {
                    assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
                    assertThat(connection.getCredentialsEncrypted()).isNotNull();
                });
    }

    @Nested
    class DataCleanup {

        @Test
        void purgeRemovesProductFeedbackFromTheWorkspace() {
            Workspace workspace = createGitLabWorkspaceWithData("product-rows");
            Long workspaceId = workspace.getId();
            long accountId = Objects.requireNonNull(
                    accountRepository.save(new Account("Product purge")).getId());
            UUID feedback = seedProductFeedback(workspaceId, accountId);

            workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug());

            assertThat(jdbcTemplate.queryForList("SELECT id FROM product_feedback WHERE id = ?", UUID.class, feedback))
                    .isEmpty();
        }

        @Test
        void purgeDeletesAllWorkspaceScopedData() {
            User owner = persistUser("cleanup-owner");
            Workspace workspace = createPatWorkspace(
                    new CreateWorkspaceRequestDTO(
                            "cleanup-ws",
                            "Cleanup Test",
                            "cleanup-group",
                            null,
                            IntegrationKind.GITLAB,
                            "glpat-cleanup-token",
                            null,
                            null,
                            null),
                    owner);
            Long workspaceId = workspace.getId();

            // Add a monitored repository (saved directly — purge reloads workspace with EAGER
            // fetch)
            RepositoryToMonitor monitor = new RepositoryToMonitor();
            monitor.setNativeId(1L);
            monitor.setNameWithOwner("cleanup-group/repo");
            monitor.setWorkspaceId(workspace.getId());
            monitor.setConnectionId(WorkspaceTestFixtures.sourceId(workspace.getId()));
            repositoryToMonitorRepository.save(monitor);

            // Add slug history
            WorkspaceSlugHistory slugHistory = new WorkspaceSlugHistory();
            slugHistory.setWorkspace(workspace);
            slugHistory.setOldSlug("old-cleanup");
            slugHistory.setNewSlug("cleanup-ws");
            slugHistory.setChangedAt(Instant.now());
            workspaceSlugHistoryRepository.save(slugHistory);

            // Add activity event
            activityEventRepository.insertIfAbsent(
                    UUID.randomUUID(),
                    "test:cleanup:" + System.currentTimeMillis(),
                    ActivityEventType.REVIEW_COMMENTED.name(),
                    Instant.now(),
                    owner.getId(),
                    workspaceId,
                    null,
                    "pull_request",
                    1L);

            // Purge
            workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug());

            Workspace purged = workspaceRepository.findById(workspaceId).orElseThrow();
            assertThat(purged.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
            assertThat(jdbcTemplate.queryForList(
                            "SELECT kind FROM privacy_journal WHERE kind='WORKSPACE_PURGED' AND refs->>'workspaceId'=?",
                            String.class,
                            workspaceId.toString()))
                    .containsExactly("WORKSPACE_PURGED");

            assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspaceId))
                    .isEmpty();
            assertThat(workspaceSlugHistoryRepository.findByWorkspaceOrderByChangedAtDesc(purged))
                    .isEmpty();
            assertThat(workspaceMembershipRepository.findByWorkspace_Id(workspaceId))
                    .isEmpty();
            assertThat(activityEventRepository.countByWorkspaceId(workspaceId)).isZero();
        }
    }

    @Nested
    class Idempotency {

        @Test
        @DisplayName("purging an already-purged workspace is a no-op")
        void purgeIsIdempotent() {
            User owner = persistUser("idempotent-owner");
            Workspace workspace = createPatWorkspace(
                    new CreateWorkspaceRequestDTO(
                            "idempotent-ws",
                            "Idempotent Test",
                            "idempotent-group",
                            null,
                            IntegrationKind.GITLAB,
                            "glpat-idempotent-token",
                            null,
                            null,
                            null),
                    owner);

            Workspace first = workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug());
            assertThat(first.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);

            // Second purge — should be no-op, no exception
            Workspace second = workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug());
            assertThat(second.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
            assertThat(second.getId()).isEqualTo(first.getId());
        }
    }

    @Nested
    class Quiescence {

        @Test
        void purgeRefusesActiveIntegrationSync() {
            Workspace workspace = createGitLabWorkspaceWithData("active-sync");
            var connection =
                    connectionRepository.findByWorkspaceId(workspace.getId()).getFirst();
            SyncJob job = new SyncJob(
                    workspace.getId(),
                    connection.getId(),
                    connection.getKind(),
                    SyncJobType.RECONCILIATION,
                    SyncJobTrigger.MANUAL,
                    null);
            job.setStatus(SyncJobStatus.RUNNING);
            syncJobRepository.saveAndFlush(job);

            assertThatThrownBy(() -> workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug()))
                    .isInstanceOf(WorkspacePurgeBlockedException.class)
                    .hasMessageContaining("active integration sync");

            assertThat(workspaceRepository
                            .findById(workspace.getId())
                            .orElseThrow()
                            .getStatus())
                    .isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        }

        @Test
        void purgeRefusesQueuedAgentWork() {
            Workspace workspace = createGitLabWorkspaceWithData("queued-agent");
            var work = modelFixtures.work(workspace, "queued-work-" + workspace.getId(), "scm.pull_request", 1L);
            var job = work.job();
            ReviewJobFixtures.withStatus(job, ReviewJobStatus.QUEUED);
            agentJobRepository.saveAndFlush(job);

            assertThatThrownBy(() -> workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug()))
                    .isInstanceOf(WorkspacePurgeBlockedException.class)
                    .hasMessage(
                            "You cannot delete this workspace while AI runs are queued, running, or waiting for feedback"
                                    + " delivery. Cancel queued and running runs, wait for pending feedback delivery to finish,"
                                    + " then try again.");

            assertThat(workspaceRepository
                            .findById(workspace.getId())
                            .orElseThrow()
                            .getStatus())
                    .isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        }
    }

    @Nested
    class SharedEntityProtection {

        @Test
        void purgePreservesOrganization() {
            Workspace workspace = createGitLabWorkspaceWithData("org-protect");
            Long workspaceId = workspace.getId();
            Long orgId = WorkspaceTestFixtures.organizationOf(workspace);
            assertNotNull(orgId);

            workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug());

            // Workspace org link cleared
            Workspace purged = workspaceRepository.findById(workspaceId).orElseThrow();
            assertThat(WorkspaceTestFixtures.organizationOf(purged)).isNull();

            // Organization entity still exists
            assertThat(organizationRepository.findById(orgId)).isPresent();
        }
    }

    @Nested
    class SensitiveFieldClearing {

        @Test
        void purgeClearsCredentialBlobsOnConnections() {
            Workspace workspace = createGitLabWorkspaceWithData("sensitive");
            Long workspaceId = workspace.getId();

            // Pre-purge: the GitLab Connection from createGitLabWorkspaceWithData carries an
            // encrypted PAT blob and is ACTIVE.
            var connections = connectionRepository.findByWorkspaceId(workspaceId);
            assertThat(connections).isNotEmpty();
            assertThat(connections)
                    .anyMatch(c -> c.getKind() == IntegrationKind.GITLAB
                            && c.getState() == ConnectionState.ACTIVE
                            && c.getCredentialsEncrypted() != null);

            workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug());

            // Post-purge: every Connection is DISCONNECTED and its credential blob is null.
            var postPurge = connectionRepository.findByWorkspaceId(workspaceId);
            assertThat(postPurge).allMatch(c -> c.getState() == ConnectionState.DISCONNECTED);
            assertThat(postPurge).allMatch(c -> c.getCredentialsEncrypted() == null);
            assertThat(postPurge).allMatch(c -> c.getCredentialsAlg() == null);
        }
    }

    @Nested
    class ConversationCleanup {

        @Test
        void shouldDeleteEveryHephaestusConversationWhenTheWorkspaceIsPurged() {
            User owner = persistUser("chat-cleanup-owner");
            Workspace workspace = createPatWorkspace(
                    new CreateWorkspaceRequestDTO(
                            "chat-cleanup-ws",
                            "Chat Cleanup",
                            "chat-cleanup-group",
                            null,
                            IntegrationKind.GITLAB,
                            "glpat-chat-cleanup-token",
                            null,
                            null,
                            null),
                    owner);

            Conversation main = conversations.findOrCreateMain(workspace.getId(), accountId(owner));
            ConversationEntry question = conversationEntries.append(
                    workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Question A"));
            Conversation thread = conversations.openThread(workspace.getId(), question.getId());
            ConversationEntry answer = conversationEntries.append(
                    workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Answer A"));
            UUID basis = UUID.randomUUID();
            jdbcTemplate.update(
                    "INSERT INTO text_source (basis_id, entry_id, source_kind, source_revision, workspace_id)"
                            + " VALUES (?, ?, 'ENTRY', 0, ?)",
                    basis,
                    question.getId(),
                    workspace.getId());
            jdbcTemplate.update("UPDATE conversation_entry SET basis_id = ? WHERE id = ?", basis, answer.getId());

            workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug());

            assertThat(conversationRepository.findById(main.getId())).isEmpty();
            assertThat(conversationRepository.findById(thread.getId())).isEmpty();
            assertThat(conversationEntryRepository.findById(question.getId())).isEmpty();
            assertThat(conversationEntryRepository.findById(answer.getId())).isEmpty();
            assertThat(jdbcTemplate.queryForList(
                            "SELECT entry_id FROM text_source WHERE basis_id = ?", UUID.class, basis))
                    .isEmpty();
        }
    }

    @Test
    @WithAdminUser
    void shouldAllowOwnerToPurgeWorkspace() {
        Workspace workspace = createGitLabWorkspaceWithData("owner-purge");

        webTestClient
                .delete()
                .uri("/workspaces/{workspaceSlug}", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        // One row names the request of the owner, and one the end of the deletion.
        AuditedRequestCheck.acceptBulk(WorkspaceController.class, "purgeWorkspace", 2);

        Workspace purged = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(purged.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
    }

    @Test
    @WithMentorUser
    void shouldDenyPurgeWhenUserIsNotOwner() {
        User owner = persistUser("non-owner-test-owner");
        Workspace workspace = createPatWorkspace(
                new CreateWorkspaceRequestDTO(
                        "non-owner-ws",
                        "Non-Owner Test",
                        "non-owner-group",
                        null,
                        IntegrationKind.GITLAB,
                        "glpat-non-owner-token",
                        null,
                        null,
                        null),
                owner);

        User mentorUser = persistUser("mentor");
        ensureMembership(workspace, mentorUser, Membership.WorkspaceRole.MEMBER);

        webTestClient
                .delete()
                .uri("/workspaces/{workspaceSlug}", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        Workspace unchanged = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    private Workspace createBareWorkspace(String slug) {
        User owner = persistUser(slug + "-owner");
        return createPatWorkspace(
                new CreateWorkspaceRequestDTO(
                        slug,
                        "Purge Test " + slug,
                        slug + "-group",
                        null,
                        IntegrationKind.GITLAB,
                        "glpat-slack-" + slug,
                        null,
                        null,
                        null),
                owner);
    }

    @Nested
    class SlackCleanup {

        private static String slackTs(Instant instant) {
            return String.format("%010d.000000", instant.getEpochSecond());
        }

        private SlackThread insertThread(Long workspaceId, String slackChannelId, String slackThreadTs, String lastTs) {
            SlackThread thread = new SlackThread();
            thread.setWorkspaceId(workspaceId);
            thread.setSlackChannelId(slackChannelId);
            thread.setSlackThreadTs(slackThreadTs);
            thread.setFirstTs(lastTs);
            thread.setLastTs(lastTs);
            thread.setMessageCount(1);
            return slackThreadRepository.save(thread);
        }

        @Test
        @DisplayName("retention sweep processes each workspace independently: B's recent message"
                + " survives A's expired prune")
        void retentionSweepIsWorkspaceIsolated() {
            // Age-based pruning itself (which ts survives, message-grain vs. thread-grain) is
            // proven by
            // SlackRetentionErasureIntegrationTest; this is the cross-workspace delta it doesn't
            // cover — that the
            // sweep loop enumerates workspaces independently, so A's expired data cannot affect B's
            // recent data.
            // Neither workspace has a Slack Connection, so both resolve to DEFAULT_RETENTION_DAYS
            // (30d).
            Instant now = Instant.now();
            Workspace a = createBareWorkspace("slack-retain-a");
            Workspace b = createBareWorkspace("slack-retain-b");
            String aExpired = slackTs(now.minus(Duration.ofDays(40)));
            String bRecent = slackTs(now);
            insertThread(a.getId(), "C1", aExpired, aExpired);
            insertThread(b.getId(), "C1", bRecent, bRecent);
            insertMessage(a.getId(), aExpired, aExpired, now.minus(Duration.ofDays(40)));
            insertMessage(b.getId(), bRecent, bRecent, now);

            slackRetentionSweeper.sweepNow();

            assertThat(slackMessageRepository.countByWorkspaceId(a.getId())).isZero();
            assertThat(slackMessageRepository.countByWorkspaceId(b.getId())).isEqualTo(1);
        }

        @Test
        @DisplayName("purge empties every Slack table for the workspace while other workspaces stay" + " intact")
        void purgeEmptiesAllSlackTables() {
            // Seed all four Slack tables for both A and B.
            Instant now = Instant.now();
            Workspace a = createBareWorkspace("slack-purge-a");
            Workspace b = createBareWorkspace("slack-purge-b");
            insertMessage(a.getId(), "300.1", "300.1", now);
            insertMessage(b.getId(), "400.1", "400.1", now);
            seedAggregates(a, "CA", "300.1");
            seedAggregates(b, "CB", "400.1");

            workspaceLifecycleService.purgeWorkspace(a.getWorkspaceSlug());

            // A's Slack rows are empty; B's rows are untouched.
            assertThat(slackMessageRepository.countByWorkspaceId(a.getId())).isZero();
            assertThat(slackThreadRepository.countByWorkspaceId(a.getId())).isZero();
            assertThat(slackMonitoredChannelRepository.countByWorkspaceId(a.getId()))
                    .isZero();
            assertThat(slackDmConversations(a)).isZero();
            assertThat(slackOptOuts(a)).isZero();

            assertThat(slackMessageRepository.countByWorkspaceId(b.getId())).isEqualTo(1);
            assertThat(slackThreadRepository.countByWorkspaceId(b.getId())).isEqualTo(1);
            assertThat(slackMonitoredChannelRepository.countByWorkspaceId(b.getId()))
                    .isEqualTo(1);
            assertThat(slackDmConversations(b)).isEqualTo(1);
            assertThat(slackOptOuts(b)).isEqualTo(1);
        }

        @Test
        void shouldEraseDeliveredAndPreparedJudgmentsWhenWorkspaceIsPurged() {
            Workspace erasedWorkspace = createBareWorkspace("delivered-purge-a");
            Workspace retainedWorkspace = createBareWorkspace("delivered-purge-b");
            SlackThread erasedThread = insertThread(erasedWorkspace.getId(), "CA", "700.1", "700.1");
            SlackThread retainedThread = insertThread(retainedWorkspace.getId(), "CB", "800.1", "800.1");
            DerivedConversation erased = seedDerivedConversation(erasedWorkspace, erasedThread.getId());
            DerivedConversation retained = seedDerivedConversation(retainedWorkspace, retainedThread.getId());
            assertDerivedConversationExists(erased);

            workspaceLifecycleService.purgeWorkspace(erasedWorkspace.getWorkspaceSlug());

            assertDerivedConversationErased(erased);
            assertDerivedConversationExists(retained);
            assertThat(conversationEntryRepository.findById(erased.messageId())).isEmpty();
            assertThat(conversationEntryRepository.findById(retained.messageId()))
                    .isPresent();
        }

        private record DerivedConversation(
                long workspaceId, List<UUID> practiceResultIds, UUID preparedId, UUID deliveredId, UUID messageId) {}

        private void assertDerivedConversationExists(DerivedConversation derived) {
            assertThat(practiceResultRepository.findAllById(derived.practiceResultIds()))
                    .hasSize(2);
            assertThat(feedbackRepository.findById(derived.preparedId()))
                    .get()
                    .extracting(Feedback::getState)
                    .isEqualTo(FeedbackState.READY);
            assertThat(feedbackRepository.findById(derived.deliveredId()))
                    .get()
                    .extracting(Feedback::getState)
                    .isEqualTo(FeedbackState.DELIVERED);
            assertThat(boundFeedbackIds(derived))
                    .containsExactlyInAnyOrder(derived.preparedId(), derived.deliveredId());
            assertThat(feedbackCopyRepository.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(
                            derived.workspaceId(), derived.deliveredId()))
                    .singleElement()
                    .extracting(FeedbackCopy::getConversationEntryId)
                    .isEqualTo(derived.messageId());
        }

        private void assertDerivedConversationErased(DerivedConversation derived) {
            assertThat(practiceResultRepository.findAllById(derived.practiceResultIds()))
                    .isEmpty();
            assertThat(feedbackRepository.findById(derived.preparedId())).isEmpty();
            assertThat(feedbackRepository.findById(derived.deliveredId())).isEmpty();
            assertThat(boundFeedbackIds(derived)).isEmpty();
            assertThat(feedbackCopyRepository.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(
                            derived.workspaceId(), derived.deliveredId()))
                    .isEmpty();
        }

        private List<@Nullable UUID> boundFeedbackIds(DerivedConversation derived) {
            return jdbcTemplate.queryForList(
                    "SELECT feedback_id FROM text_source WHERE feedback_id IN (?, ?)",
                    UUID.class,
                    derived.preparedId(),
                    derived.deliveredId());
        }

        /** Seed both a never-delivered and a delivered judgment for one conversation. */
        private DerivedConversation seedDerivedConversation(Workspace workspace, long threadId) {
            User owner = persistUser("conv-" + workspace.getId() + "-subject");
            Conversation conversation = conversations.findOrCreateMain(workspace.getId(), accountId(owner));
            ConversationEntry message = conversationEntries.append(
                    workspace.getId(),
                    conversation.getId(),
                    ConversationLedgerFixtures.hephaestus("Delivered guidance"));

            var work = modelFixtures.work(workspace, "conv-practice-" + workspace.getId(), "chat.thread", threadId);
            var first = modelFixtures.result(work, accountId(owner), "Result title");
            var second = modelFixtures.result(work, accountId(owner), "Result title");
            List<UUID> practiceResultIds = List.of(first.getId(), second.getId());
            var prepared = modelFixtures.feedback(
                    first, FeedbackDestination.CONVERSATION, FeedbackState.READY, "Prepared guidance");
            var delivered = modelFixtures.feedback(
                    second, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, "Delivered guidance");
            UUID copyId = FeedbackIds.copy(delivered.getId(), FeedbackCopyKind.CHAT_TURN, 0);
            feedbackCopyRepository.saveAndFlush(FeedbackCopy.builder()
                    .id(copyId)
                    .writeKey(copyId.toString())
                    .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                    .workspaceId(workspace.getId())
                    .feedbackId(delivered.getId())
                    .kind(FeedbackCopyKind.CHAT_TURN)
                    .state(FeedbackCopyState.POSTED)
                    .writeStartedAt(Instant.now())
                    .conversationEntryId(message.getId())
                    .postedAt(Instant.now())
                    .createdAt(Instant.now())
                    .build());
            return new DerivedConversation(
                    workspace.getId(), practiceResultIds, prepared.getId(), delivered.getId(), message.getId());
        }
    }

    private long slackOptOuts(Workspace workspace) {
        return Objects.requireNonNull(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM slack_participant_consent WHERE workspace_id = ? AND ingestion_opted_out",
                Long.class,
                workspace.getId()));
    }

    private long slackDmConversations(Workspace workspace) {
        return Objects.requireNonNull(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM conversation WHERE workspace_id = ? AND slack_user_id IS NOT NULL",
                Long.class,
                workspace.getId()));
    }
}
