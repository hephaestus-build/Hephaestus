package de.tum.cit.aet.hephaestus.accounts.privacy;

import static de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.VerifiedAccountAbsorption;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.AccessTokenAdmission;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.AccountProvisioningService;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.ProviderBinding;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.ProviderBoundToken;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.AppInstallationCredential;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.sync.SyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackDirectChanges;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention.SlackRetentionPurger;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.ExternalCopiesFoundOnResume;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredAccounts;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredMemberships;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredNamespaceErasures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredNotificationPreferences;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredPeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredResearch;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSessionDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackChannelErasures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackMessageChanges;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackParticipants;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.DatabaseTestUtils;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ProviderSyncs;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.testconfig.SessionStores;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * An erasure after the recovery point, a restore to that point, then the recovery profile: the restored data is erased
 * again. The restore puts back every row of the workspace as the backup held it, as a physical restore does: no
 * trigger or foreign key runs while it writes.
 */
class ErasureRecoveryRestoreIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private VerifiedAccountAbsorption absorption;

    @TempDir
    Path directory;

    @Autowired
    private People accountReads;

    @Autowired
    private PersonDataService service;

    @Autowired
    private PersonIdentityResolver resolver;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ProviderEventStore inbox;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ActiveGitLabStops stops;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private ConnectionStrategies strategies;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private SyncJobRepository syncJobs;

    @Autowired
    private SlackChannelErasure channelErasure;

    @Autowired
    private OutlineCollectionRepository outlineCollections;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private OutlineDocumentRepository outlineDocuments;

    @Autowired
    private OutlineDocumentErasure outlineErasure;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ConnectedProjectRepository connectedProjects;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ReviewPracticeRepository assignments;

    @Autowired
    private ReviewItemRepository reviewItems;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private CheckRepository checks;

    @Autowired
    private FeedbackResponseRepository responses;

    @Autowired
    private StoredChecks stored;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private LoginProviderService loginProviders;

    @Autowired
    private LoginProviderRepository loginProviderRows;

    @Autowired
    private SystemSecrets systemSecrets;

    @Autowired
    private ProviderBinding providerBinding;

    @Autowired
    private AccountProvisioningService provisioning;

    @Autowired
    private GitProviderRegistry providerRegistry;

    @Autowired
    private IssuedJwtRepository tokens;

    private Workspace workspace;
    private Connection connection;
    private long ownerAccount;

    @BeforeEach
    void setUp() {
        String suffix = Long.toString(System.nanoTime());
        var owner = persistUser("restore-erase-owner-" + suffix);
        workspace = createWorkspace(
                "restore-erase-" + suffix, "Restore Erase", "restore-org-" + suffix, AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        ownerAccount = accountId(owner);
        long installationId = System.nanoTime();
        var github =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null));
        github.setCredentials(new AppInstallationCredential(installationId, "app"), credentials);
        ConnectionFixtures.reachState(github, ConnectionState.ACTIVE);
        connection = connections.save(github);
        var monitor = connectedRepository(workspace, workspace.getAccountLogin() + "/restore-erase", 1L);
        monitors.save(monitor);
    }

    private long indexChange(Workspace scope, long connectionId, boolean github, long nativeId) {
        var kind = new ItemKind(github ? ItemKind.GITHUB_PULL_REQUEST : ItemKind.GITLAB_MERGE_REQUEST);
        return WorkFixtures.supply(scope.getId(), connectionId, kind, Long.toString(nativeId), null)
                .itemId();
    }

    /** The backup still has the work and the note. The recovered facts identify the copies to remove. */
    private UUID restoredCase(List<PersonIdentity> roles) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long item = indexChange(workspace, connection.getId(), true, System.nanoTime());
        var id = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO evaluation_case(id,workspace_id,account_id,item_id,item_version,captured_at,dependencies,note,note_edited_at)
                VALUES(?,?,?,?,'version',now(),CAST(? AS jsonb),'note',now())
                """,
                id,
                workspace.getId(),
                ownerAccount,
                item,
                mapper.writeValueAsString(Map.of(
                        "kind",
                        "github.pull_request",
                        "roles",
                        roles,
                        "identities",
                        List.of(),
                        "repositories",
                        List.of(),
                        "writers",
                        List.of(),
                        "discussion",
                        List.of(),
                        "sourceRepositories",
                        List.of(),
                        "limitations",
                        List.of())));
        return id;
    }

    private boolean hasCase(UUID id) {
        return !PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT id FROM evaluation_case WHERE workspace_id=? AND id=?",
                        UUID.class,
                        workspace.getId(),
                        id)
                .isEmpty();
    }

    @Test
    void shouldDisconnectAgainAConnectionThatARestoreBroughtBack() throws Exception {
        long event = StoredEventHandling.stored(inbox, jdbc, workspace.getId(), "github.org.app.issues");
        var backup = Backup.of(jdbc, workspace.getId());
        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                connection,
                ConnectionLifecycle.Cause.byAccount(
                        "DISCONNECT",
                        "ADMIN",
                        persistAccount("restore administrator " + UUID.randomUUID())
                                .getId(),
                        UUID.randomUUID().toString(),
                        null),
                strategy(IntegrationKind.GITHUB));
        assertThat(monitors.findByWorkspaceId(workspace.getId())).isEmpty();

        backup.restore();
        assertThat(state()).as("the restore brought the connection back").isEqualTo(ConnectionState.ACTIVE);
        assertThat(monitors.findByWorkspaceId(workspace.getId())).hasSize(1);
        var saved = restoredCase(List.of());

        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"CONNECTION_ERASED","refs":{"workspaceId":%d,"connectionId":%d}}]}
                """.formatted(workspace.getId(), connection.getId());
        recover(manifest);
        assertThat(hasCase(saved)).isFalse();

        assertThat(state()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connections.findById(connection.getId()).orElseThrow().getCredentialsEncrypted())
                .as("erasure releases the credential at once")
                .isNull();
        assertThat(monitors.findByWorkspaceId(workspace.getId())).isEmpty();
        assertThat(fixtureRows.queryForMap(
                        "SELECT state, octet_length(payload) AS bytes FROM provider_event WHERE id = ?", event))
                .containsEntry("state", "DONE")
                .containsEntry("bytes", 0);
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(state()).isEqualTo(ConnectionState.DISCONNECTED);

        // A later backup holds the connection reconnected on the same row, beside this recovery's audit history.
        var history =
                fixtureRows.queryForList("SELECT * FROM connection_audit WHERE workspace_id = ?", workspace.getId());
        backup.with("connection_audit", history).restore();
        assertThat(state()).isEqualTo(ConnectionState.ACTIVE);
        recover(manifest);
        assertThat(state())
                .as("an earlier recovery's audit row does not make the disconnect look recorded")
                .isEqualTo(ConnectionState.DISCONNECTED);
    }

    /** A removal closes the connection and keeps the data; its erasure comes later, on the date. */
    @Test
    void shouldEndAgainARemovedConnectionAndKeepTheDateAndTheErasureThatFollowed() throws Exception {
        var slack = ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T-restore", null, null));
        slack.setCredentials(new BearerToken("xoxb-restored", null), credentials);
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        long slackId = Objects.requireNonNull(connections.save(slack).getId());
        long failed = StoredEventHandling.leased(inbox, jdbc, workspace.getId(), "slack.T-restore.C-restore.message");
        assertThat(inbox.dead(failed, 1, "Failure", Duration.ZERO)).isTrue();
        long message = slackMessage("1700000201.000100", "Words that wait for the date");
        var beforeRemoval = Backup.of(jdbc, workspace.getId());
        Instant eraseAfter = Instant.now().plus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        String removed = """
                {"kind":"CONNECTION_REMOVED","refs":{"workspaceId":%d,"connectionId":%d,"eraseAfter":"%s",
                 "providerResourceCleanupOwed":false}}""".formatted(workspace.getId(), slackId, eraseAfter);
        String erased = """
                {"kind":"CONNECTION_ERASED","refs":{"workspaceId":%d,"connectionId":%d}}""".formatted(workspace.getId(), slackId);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[%s]}""";

        recover(manifest.formatted(removed));

        var waiting = connections.findById(slackId).orElseThrow();
        assertThat(waiting.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(waiting.hasCredentials()).isFalse();
        assertThat(waiting.getEraseAfter()).isEqualTo(eraseAfter);
        assertThat(slackText(message)).isEqualTo("Words that wait for the date");
        var betweenRemovalAndErasure = Backup.of(jdbc, workspace.getId());

        recover(manifest.formatted(erased));
        assertThat(connections.findById(slackId).orElseThrow().getEraseAfter()).isNull();
        assertThat(slackRows("C-restore")).isZero();
        assertThat(fixtureRows.queryForList("SELECT id FROM provider_event WHERE id = ?", Long.class, failed))
                .isEmpty();

        betweenRemovalAndErasure.restore();
        assertThat(fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, failed))
                .isEqualTo("DEAD");
        assertThat(slackRows("C-restore")).isOne();
        recover(manifest.formatted(removed + "," + erased));
        assertThat(connections.findById(slackId).orElseThrow().getEraseAfter()).isNull();
        assertThat(slackRows("C-restore")).isZero();
        assertThat(fixtureRows.queryForList("SELECT id FROM provider_event WHERE id = ?", Long.class, failed))
                .isEmpty();

        beforeRemoval.restore();
        assertThat(connections.findById(slackId).orElseThrow().getState()).isEqualTo(ConnectionState.ACTIVE);
        recover(manifest.formatted(erased + "," + removed));
        var ended = connections.findById(slackId).orElseThrow();
        assertThat(ended.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(ended.getEraseAfter()).isNull();
        assertThat(slackRows("C-restore")).isZero();
    }

    /** An admin connected the same Slack workspace again before the date, so recovery must not end it. */
    @Test
    void shouldLeaveAConnectionThatAnAdminConnectedAgainBeforeTheDate() throws Exception {
        var slack = ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T-restore", null, null));
        slack.setCredentials(new BearerToken("xoxb-kept", null), credentials);
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        long slackId = Objects.requireNonNull(connections.save(slack).getId());
        long message = slackMessage("1700000202.000100", "Words that an admin kept");
        Instant removedAt = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"CONNECTION_KEPT","recordedAt":"%s","refs":{"workspaceId":%d,"connectionId":%d}},
                 {"kind":"CONNECTION_REMOVED","recordedAt":"%s",
                  "refs":{"workspaceId":%d,"connectionId":%d,"eraseAfter":"%s","providerResourceCleanupOwed":false}}]}
                """.formatted(
                        removedAt.plusSeconds(60),
                        workspace.getId(),
                        slackId,
                        removedAt,
                        workspace.getId(),
                        slackId,
                        removedAt.plus(7, ChronoUnit.DAYS)));

        var kept = connections.findById(slackId).orElseThrow();
        assertThat(kept.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(kept.hasCredentials()).isTrue();
        assertThat(kept.getEraseAfter()).isNull();
        assertThat(slackText(message)).isEqualTo("Words that an admin kept");
    }

    /** The backup is from the days between the removal and the reconnect, so it holds the connection as ended. */
    @Test
    void shouldGiveAnAdminTimeToConnectAgainWhenTheRestoreHoldsAKeptConnectionAsEnded() throws Exception {
        var slack = ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T-restore", null, null));
        ConnectionFixtures.removeAndKeepData(slack, Instant.now().minus(1, ChronoUnit.DAYS));
        long slackId = Objects.requireNonNull(connections.save(slack).getId());
        long message = slackMessage("1700000203.000100", "Words that an admin kept");
        Instant keptAt = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"CONNECTION_KEPT","recordedAt":"%s","refs":{"workspaceId":%d,"connectionId":%d}}]}
                """.formatted(keptAt, workspace.getId(), slackId));

        assertThat(connections.findById(slackId).orElseThrow().getEraseAfter())
                .isAfter(Instant.now().plus(6, ChronoUnit.DAYS));
        assertThat(erasures.eraseDue(workspace.getId(), slackId)).isEqualTo(ConnectionErasures.Outcome.SKIPPED);
        assertThat(slackText(message)).isEqualTo("Words that an admin kept");
    }

    /** Also for a deletion that an owner asked for and that had not ended: the restore must not keep the workspace. */
    @ParameterizedTest
    @EnumSource(names = {"WORKSPACE_PURGED", "WORKSPACE_DELETION_REQUESTED"})
    void shouldPurgeAgainAWorkspaceThatARestoreBroughtBack(PrivacyJournalKind kind) throws Exception {
        var backup = Backup.of(jdbc, workspace.getId());
        purgeIdle(lifecycle, workspace.getWorkspaceSlug());
        assertThat(status()).isEqualTo("PURGED");

        backup.restore();
        assertThat(status()).as("the restore brought the workspace back").isEqualTo("ACTIVE");
        assertThat(monitors.findByWorkspaceId(workspace.getId())).hasSize(1);
        assertThat(memberships()).isPositive();
        // Work in flight at the recovery point stays in the restore; the guards that would wait for it do not run.
        syncJobs.saveAndFlush(new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));

        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"%s","refs":{"workspaceId":%d}}]}
                """.formatted(kind, workspace.getId());
        recover(manifest);

        assertThat(status()).isEqualTo("PURGED");
        assertThat(monitors.findByWorkspaceId(workspace.getId())).isEmpty();
        assertThat(memberships()).isZero();
        assertThat(state()).isEqualTo(ConnectionState.DISCONNECTED);
        recover(manifest);
        assertThat(status()).isEqualTo("PURGED");
    }

    @Test
    void shouldEraseAgainTheNamespaceThatAnAdminErasedAfterTheBackup() throws Exception {
        String login = personalLogin();
        purgeIdle(lifecycle, workspace.getWorkspaceSlug());
        var backup = Backup.of(jdbc, workspace.getId());
        eraseNamespace("[" + connection.getId() + "]");
        assertThat(namespaceNames()).noneMatch(name -> name.contains(login));
        String manifest = recordedAfter(backup);

        backup.restore();
        assertThat(namespaceNames())
                .as("the restore brought the login back on the workspace and its connection")
                .filteredOn(login::equals)
                .hasSize(2);

        recover(manifest);

        var erased = namespaceNames();
        assertThat(erased).noneMatch(name -> name.contains(login)).contains("Erased workspace", "Erased connection");
        recover(manifest);
        assertThat(namespaceNames()).isEqualTo(erased);
    }

    /** The backup holds the workspace live, so its purge must replay before the erasure of its namespace. */
    @Test
    void shouldEraseAgainTheNamespaceOfAWorkspaceThatWasPurgedAfterTheBackup() throws Exception {
        String login = personalLogin();
        var backup = Backup.of(jdbc, workspace.getId());
        purgeIdle(lifecycle, workspace.getWorkspaceSlug());
        eraseNamespace("[]");
        String manifest = recordedAfter(backup);

        backup.restore();
        assertThat(status()).isEqualTo("ACTIVE");
        recover(manifest);

        assertThat(status()).isEqualTo("PURGED");
        assertThat(fixtureRows.queryForObject(
                        "SELECT account_login FROM workspace WHERE id = ?", String.class, workspace.getId()))
                .startsWith("erased-" + workspace.getId());
        assertThat(connections.findById(connection.getId()).orElseThrow().getDisplayName())
                .as("the admin did not name the connection")
                .isEqualTo(login);
    }

    /** Makes the workspace a person's own, with the person's login on the workspace and on its connection. */
    private String personalLogin() {
        String login = "legacy-login-" + System.nanoTime();
        fixtureRows.update(
                "UPDATE workspace SET account_type = 'USER', account_login = ? WHERE id = ?", login, workspace.getId());
        fixtureRows.update("UPDATE connection SET display_name = ? WHERE id = ?", login, connection.getId());
        return login;
    }

    private void eraseNamespace(String connectionIds) {
        long admin = Objects.requireNonNull(persistOrganizationAdmin("Person data admin " + UUID.randomUUID())
                .getId());
        webTestClient
                .post()
                .uri("/admin/person-data/erased-namespaces")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"workspaceId\":%d,\"connectionIds\":%s}".formatted(workspace.getId(), connectionIds))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private List<String> namespaceNames() {
        return fixtureRows
                .queryForList(
                        "SELECT unnest(ARRAY[w.account_login, w.slug, w.display_name, c.display_name])"
                                + " FROM workspace w JOIN connection c ON c.workspace_id = w.id WHERE w.id = ?",
                        String.class,
                        workspace.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** The manifest of the workspace's facts after the backup, as the journal recorded them. */
    private String recordedAfter(Backup backup) {
        String manifest = manifestOf(
                "id > ? AND refs->>'workspaceId' = ?", backup.journalThrough(), String.valueOf(workspace.getId()));
        assertThat(manifest).contains("NAMESPACE_ERASED");
        return manifest;
    }

    /** The manifest of the journal rows that match, as the journal recorded them. */
    private String manifestOf(String condition, Object... values) {
        var facts = fixtureRows.query(
                "SELECT kind, entry_id, recorded_at, refs::text FROM privacy_journal WHERE " + condition
                        + " ORDER BY id",
                (row, index) -> """
                        {"kind":"%s","entryId":"%s","recordedAt":"%s","refs":%s}""".formatted(
                                row.getString(1),
                                row.getObject(2, UUID.class),
                                Objects.requireNonNull(row.getTimestamp(3)).toInstant(),
                                row.getString(4)),
                values);
        assertThat(facts).isNotEmpty();
        return """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[%s]}
                """.formatted(String.join(",", facts));
    }

    @Test
    void shouldRefuseEverySignInThroughAProviderThatAnAdminDeletedAfterTheBackup() throws Exception {
        var closed = loginProvider("closed-" + System.nanoTime());
        var open = loginProvider("open-" + System.nanoTime());
        long person = signIn(closed, "known");
        long elsewhere = signIn(closed, "linked-elsewhere");
        link(elsewhere, open);
        UUID session = session(person);
        UUID sessionElsewhere = session(elsewhere);
        var row = fixtureRows.queryForMap("SELECT * FROM login_provider WHERE id = ?", closed.getId());
        var backup = Backup.of(jdbc, workspace.getId());
        loginProviders.delete(closed.getRegistrationId());
        String manifest = deletionOf(closed);
        assertThat(manifest)
                .as("the fact names the provider by its internal ID only")
                .doesNotContain(closed.getRegistrationId(), closed.getBaseUrl(), closed.getClientId());

        backup.restore();
        Backup.insert(jdbc, "login_provider", row, Set.of());
        assertThat(signIn(closed, "known"))
                .as("the restore opened the provider again")
                .isEqualTo(person);

        var events = recovering(manifest);

        assertThatThrownBy(() -> signIn(closed, "known")).isInstanceOf(OAuth2AuthenticationException.class);
        assertThatThrownBy(() -> signIn(closed, "new-person")).isInstanceOf(OAuth2AuthenticationException.class);
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM identity WHERE server_id = ? AND provider_user_key = 'new-person'",
                        Long.class,
                        namespace(closed)))
                .isZero();
        assertThat(loginProviders.findEnabled(closed.getRegistrationId())).isEmpty();
        assertThat(revoked(session))
                .as("only the deleted provider signs this person in")
                .isTrue();
        assertThat(revoked(sessionElsewhere))
                .as("another provider still signs this person in")
                .isFalse();
        assertThat(signIn(open, "linked-elsewhere-" + elsewhere)).isEqualTo(elsewhere);
        assertThat(completionValue(events, "person_data.recovery.login_provider.available"))
                .isEqualTo(true);
    }

    /** The replacement was added after the backup, so the restore holds no other provider. */
    @Test
    void shouldTurnOffTheLastLoginProviderAndSayThatNobodyCanSignIn() throws Exception {
        var enabledBefore = fixtureRows.queryForList("SELECT id FROM login_provider WHERE enabled", Long.class);
        fixtureRows.update("UPDATE login_provider SET enabled = FALSE");
        try {
            var closed = loginProvider("last-" + System.nanoTime());
            long person = signIn(closed, "last-person");
            var row = fixtureRows.queryForMap("SELECT * FROM login_provider WHERE id = ?", closed.getId());
            var backup = Backup.of(jdbc, workspace.getId());
            var replacement = loginProvider("replacement-" + System.nanoTime());
            loginProviders.delete(closed.getRegistrationId());
            String manifest = deletionOf(closed);
            backup.restore();
            Backup.insert(jdbc, "login_provider", row, Set.of());
            fixtureRows.update("DELETE FROM login_provider WHERE id = ?", replacement.getId());

            var events = recovering(manifest);

            assertThatThrownBy(() -> signIn(closed, "last-person")).isInstanceOf(OAuth2AuthenticationException.class);
            assertThat(completionValue(events, "person_data.recovery.login_provider.available"))
                    .isEqualTo(false);
            assertThat(events)
                    .filteredOn(event -> event.getLevel() == Level.WARN)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .anyMatch(message -> message.startsWith("No enabled login provider is left"));
            fixtureRows.update("UPDATE login_provider SET enabled = TRUE WHERE id = ?", closed.getId());
            assertThat(signIn(closed, "last-person"))
                    .as("an operator can turn the provider on again")
                    .isEqualTo(person);
        } finally {
            for (Long id : enabledBefore)
                fixtureRows.update("UPDATE login_provider SET enabled = TRUE WHERE id = ?", id);
        }
    }

    @Test
    void shouldKeepALoginProviderThatAnAdminAddedAgain() throws Exception {
        loginProvider("beside-" + System.nanoTime());
        var deleted = loginProvider("again-" + System.nanoTime());
        var backup = Backup.of(jdbc, workspace.getId());
        loginProviders.delete(deleted.getRegistrationId());
        String manifest = deletionOf(deleted);
        var again = loginProvider(deleted.getRegistrationId());
        assertThat(again.getId()).isNotEqualTo(deleted.getId());
        long person = signIn(again, "came-back");
        UUID session = session(person);
        backup.restore();

        recover(manifest);

        assertThat(signIn(again, "came-back")).isEqualTo(person);
        assertThat(revoked(session)).isFalse();
    }

    private LoginProvider loginProvider(String registrationId) {
        var provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(LoginProvider.ProviderType.GITLAB);
        provider.setDisplayName("Recovery GitLab");
        provider.setBaseUrl("https://" + registrationId + ".example");
        provider.setServerId(providerRegistry.resolveServerId(provider.getType().name(), provider.getBaseUrl()));
        provider.setClientId("client-of-" + registrationId);
        provider.replaceClientSecret("test-client-secret", systemSecrets);
        provider.setScopes("read_user");
        return loginProviderRows.saveAndFlush(provider);
    }

    /** Completes a sign-in as the callback does, against the provider's current row. */
    private long signIn(LoginProvider provider, String subject) {
        return signIn(provider, subject, "2020-01-01T00:00:00Z");
    }

    /** @param createdAt when the provider created the account that signs in */
    private long signIn(LoginProvider provider, String subject, String createdAt) {
        String registrationId = provider.getRegistrationId();
        var principal = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("id", subject, "username", subject, "created_at", createdAt),
                "id");
        String version = loginProviderRows
                .findByRegistrationId(registrationId)
                .orElseThrow()
                .registrationVersion();
        var token = new ProviderBoundToken(principal, principal.getAuthorities(), registrationId, version);
        return Objects.requireNonNull(providerBinding
                .provision(token, () -> provisioning.resolveOrProvision(registrationId, subject, principal, null))
                .account()
                .getId());
    }

    private void link(long account, LoginProvider provider) {
        var link = new Identity();
        link.setAccount(accounts.findById(account).orElseThrow());
        link.setServerId(namespace(provider));
        link.setProviderUserKey("linked-elsewhere-" + account);
        identities.saveAndFlush(link);
    }

    private long namespace(LoginProvider provider) {
        return providerRegistry.resolveServerId(provider.getType().name(), provider.getBaseUrl());
    }

    private UUID session(long account) {
        Instant issuedAt = Instant.now().minus(Duration.ofMinutes(5));
        UUID jti = UUID.randomUUID();
        tokens.saveAndFlush(new IssuedJwt(jti, account, issuedAt, issuedAt.plus(Duration.ofHours(1))));
        return jti;
    }

    private boolean revoked(UUID jti) {
        return tokens.findById(jti).orElseThrow().getRevokedAt() != null;
    }

    private String deletionOf(LoginProvider provider) {
        return manifestOf(
                "kind = 'LOGIN_PROVIDER_DELETED' AND refs->>'loginProviderId' = ?", String.valueOf(provider.getId()));
    }

    @Test
    void shouldForgetARestoredGoalAndExpireTheRestoredExport() throws Exception {
        UUID goal = UUID.randomUUID();
        String words = "Private goal restored from backup";
        seedGoal(goal, words);
        long export = readyExport(ownerAccount, words);
        var exports = PostgreSQLTestContainer.ownerJdbc()
                .queryForList("SELECT id, status, payload FROM account_export WHERE id = ?", export);

        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"RECORD_DELETED","refs":{"recordId":"%s"}}]}
                """.formatted(goal);
        long journal = journalMark();
        recover(manifest);
        assertThat(exportStatus(export)).isEqualTo("EXPIRED");

        UUID replacement = UUID.randomUUID();
        seedGoal(goal, words);
        seedGoal(replacement, "A new goal");
        restoreExports(exports);
        restoreJournal(journal);
        assertThat(exportStatus(export)).isEqualTo("READY");

        recover(manifest);
        recover(manifest);
        assertThat(exportStatus(export)).isEqualTo("EXPIRED");
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT payload IS NULL FROM account_export WHERE id = ?", Boolean.class, export))
                .isTrue();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            beans.getBean(OwnerScope.class).ofJob(ownerAccount);
            assertThat(fixtureRows.queryForList(
                            "SELECT id FROM learning_goal WHERE account_id = ?", UUID.class, ownerAccount))
                    .containsExactly(replacement);
        });
    }

    private void seedGoal(UUID id, String words) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            beans.getBean(OwnerScope.class).ofJob(ownerAccount);
            fixtureRows.update("""
                    INSERT INTO learning_goal (id, account_id, words, started_by, state, revision, created_at)
                    VALUES (?, ?, ?, 'PERSON', 'ACTIVE', 1, now())
                    """, id, ownerAccount, words);
        });
    }

    @Test
    void shouldEraseAgainTheOldWordsOfSlackMessagesThatTheirAuthorsChangedAfterTheRestorePoint() throws Exception {
        long edited = slackMessage("1700000001.000100", "Words before the edit");
        long deleted = slackMessage("1700000002.000200", "Words before the delete");
        var backup = Backup.of(jdbc, workspace.getId());
        // The authors' changes in Slack: an edit replaces the words, a delete tombstones the message.
        fixtureRows.update(
                "UPDATE slack.message SET text = 'Words after the edit', edited_at = now() WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                edited);
        fixtureRows.update(
                "UPDATE slack.message SET text = NULL, deleted_at = now() WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                deleted);

        backup.restore();
        assertThat(slackText(edited)).as("the restore brought the words back").isEqualTo("Words before the edit");
        assertThat(slackText(deleted)).isEqualTo("Words before the delete");

        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"SLACK_MESSAGE_CHANGED","refs":{"workspaceId":%d,"messageId":%d,"change":"EDITED"}},
                 {"kind":"SLACK_MESSAGE_CHANGED","refs":{"workspaceId":%d,"messageId":%d,"change":"DELETED"}}]}
                """.formatted(workspace.getId(), edited, workspace.getId(), deleted);
        recover(manifest);

        assertThat(slackText(edited)).isNull();
        assertThat(fixtureRows.queryForObject(
                        "SELECT edited_at IS NULL AND deleted_at IS NULL FROM slack.message WHERE id = ?",
                        Boolean.class,
                        edited))
                .as("the edited message stays, and the next history read stores Slack's words")
                .isTrue();
        assertThat(slackText(deleted)).isNull();
        assertThat(fixtureRows.queryForObject(
                        "SELECT deleted_at IS NOT NULL FROM slack.message WHERE id = ?", Boolean.class, deleted))
                .isTrue();
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(slackText(edited)).isNull();
        assertThat(slackText(deleted)).isNull();
    }

    /**
     * The session of a Mentor is outside the database, and a restore of its backup brings the words back too. {@code
     * held} stands in for it.
     */
    @Test
    void shouldForgetAgainAMessageToHephaestusThatItsAuthorDeletedInSlack() throws Exception {
        String ts = "1700000004.000400";
        String address = "personal:" + workspace.getId() + "/" + ownerAccount;
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO session (address, workspace_id, account_id, state, created_at)"
                                + " VALUES (?, ?, ?, 'OPEN', now())",
                        address,
                        workspace.getId(),
                        ownerAccount);
        var conversation = UUID.nameUUIDFromBytes((workspace.getId() + "/T-restore").getBytes(StandardCharsets.UTF_8));
        var place = UUID.nameUUIDFromBytes((conversation + "/D-restore/" + ts).getBytes(StandardCharsets.UTF_8))
                .toString();
        var held = new HashSet<>(Set.of(place));
        doAnswer(call -> {
                    assertThat(call.<String>getArgument(2)).isEqualTo("session:" + address);
                    var input = call.<JsonNode>getArgument(5).required("body");
                    assertThat(input.required("kind").asString()).isEqualTo("unsaid");
                    assertThat(input.at("/surface/conversation").asString()).isEqualTo(conversation.toString());
                    assertThat(input.at("/surface/place").asString()).isEqualTo(place);
                    held.remove(input.required("nativeId").asString());
                    return mapper.readTree("{\"ok\":true,\"value\":{\"position\":1}}");
                })
                .when(beans.getBean(RuntimeClient.class))
                .post(eq("event"), anyLong(), anyString(), anyString(), anyString(), any());
        var backup = Backup.of(jdbc, workspace.getId());
        beans.getBean(SlackDirectChanges.class)
                .changed(workspace.getId(), "T-restore", "D-restore", ts, SlackDirectChanges.Change.DELETE);
        assertThat(held).isEmpty();
        var fact = fixtureRows.queryForMap(
                "SELECT entry_id, recorded_at, refs::text AS refs FROM privacy_journal"
                        + " WHERE kind = 'SLACK_MESSAGE_CHANGED' AND refs ->> 'message' = ?",
                ts);

        backup.restore();
        held.add(place);
        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"entryId":"%s","kind":"SLACK_MESSAGE_CHANGED","recordedAt":"%s","refs":%s}]}
                """.formatted(
                        fact.get("entry_id"),
                        ((Timestamp) Objects.requireNonNull(fact.get("recorded_at"))).toInstant(),
                        fact.get("refs")));

        assertThat(held).isEmpty();
    }

    /** The fact holds no words, so the replay of an edit takes the message back as well. */
    @ParameterizedTest
    @ValueSource(strings = {"DELETED", "EDITED"})
    void shouldEndTheRestoredExportOfAMessageToHephaestusThatItsAuthorChangedInSlack(String change) throws Exception {
        long outsider = accountId(persistUser("restore-outsider-" + UUID.randomUUID()));
        long elsewhere = createWorkspace(
                        "restore-elsewhere-" + System.nanoTime(),
                        "Elsewhere",
                        "restore-elsewhere-" + System.nanoTime(),
                        AccountType.ORG,
                        persistUser("restore-elsewhere-owner-" + UUID.randomUUID()))
                .getId();
        var sessions = new SessionStores(beans.getBean(RuntimeClient.class), mapper);
        sessions.saidNow(workspace.getId(), ownerAccount);
        sessions.saidNow(elsewhere, outsider);
        long export = readyExport(ownerAccount, SessionStores.REPEATED);
        long other = readyExport(outsider, SessionStores.REPEATED);

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"entryId":"%s","kind":"SLACK_MESSAGE_CHANGED","recordedAt":"%s","refs":{"workspaceId":%d,
                  "slackTeamId":"T-restore","channelId":"D-restore","message":"1700000005.000500","through":"%s",
                  "change":"%s"}}]}
                """.formatted(UUID.randomUUID(), Instant.now(), workspace.getId(), Instant.now(), change));

        assertThat(exportStatus(export)).isEqualTo("EXPIRED");
        assertThat(exportStatus(other)).isEqualTo("READY");
    }

    /** The session can be newer than the restored database, which then has neither the message nor its thread. */
    @Test
    void shouldEndAgainWhatLookedAtTheThreadOfADeletedChannelMessageThatTheRestoreDoesNotHold() throws Exception {
        var told = tellTheOwnersSession();

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"SLACK_MESSAGE_CHANGED","refs":{"workspaceId":%d,"messageId":987654321,"change":"DELETED",
                  "itemId":987654322,"postedAt":"2026-01-02T00:00:00Z",
                  "copiesErasedThrough":"2026-01-03T00:05:00Z"}}]}
                """.formatted(workspace.getId()));

        assertThat(told).containsExactly("uncopy 2026-01-02T00:00:00Z [\"987654322\"]");
    }

    /**
     * The retention removed the thread, and the answers that repeat it stay. Then the author deletes a reply in Slack. The
     * restored backup is older than the retention, so it has the words again, under the first ID of the message.
     */
    @Test
    void shouldEndWhatLookedAtAThreadThatTheRetentionRemovedAndEndItAgainAfterARestore() throws Exception {
        long ws = workspace.getId();
        var slack = ConnectionFixtures.slack(ws, new SlackConfig("T-restore", null, null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        connections.save(slack);
        String root = "1700000010.000100";
        String reply = "1700000011.000100";
        fixtureRows.update(
                "INSERT INTO slack.channel (workspace_id, server_id, connection_id, slack_team_id, slack_channel_id, consent_state,"
                        + " consent_announced_at, created_at)"
                        + " VALUES (?, ?, ?, 'T-restore', 'C-restore', 'ACTIVE', '2023-11-01T00:00:00Z', '2023-11-01T00:00:00Z')",
                ws,
                WorkFixtures.slackServer(ws),
                slack.getId());
        long first = slackMessage(root, "Words of the first message");
        long stored = slackMessage(reply, "Words of a reply");
        fixtureRows.update("UPDATE slack.message SET slack_thread_ts = ? WHERE id = ?", root, stored);
        long item = new SlackThreadTestSupport(jdbc, slack.getId())
                .seedThread(ws, "C-restore", root, reply, 2, "{}")
                .itemId();
        var told = tellTheOwnersSession();

        var backup = Backup.of(jdbc, ws);
        beans.getBean(SlackRetentionPurger.class).purgeWorkspaceBefore(ws, Instant.parse("2024-01-01T00:00:00Z"));
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM slack.message WHERE workspace_id = ?", Long.class, ws))
                .isZero();
        assertThat(told).isEmpty();
        beans.getBean(SlackIngestService.class)
                .tombstoneMessage(
                        new Receiver(ws, Objects.requireNonNull(slack.getId())),
                        "T-restore",
                        "C-restore",
                        new SlackIngestService.Deletion(reply, root),
                        EventSteps.untracked());

        String end = "uncopy 2023-11-14T22:13:31.000100Z [\"" + item + "\"]";
        assertThat(told).containsExactly(end);
        var fact = fixtureRows.queryForMap(
                "SELECT entry_id, recorded_at, refs::text AS refs FROM privacy_journal"
                        + " WHERE kind = 'SLACK_MESSAGE_CHANGED' AND refs ->> 'itemId' = ?",
                Long.toString(item));

        backup.restore();
        assertThat(slackText(stored)).isEqualTo("Words of a reply");
        told.clear();
        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"entryId":"%s","kind":"SLACK_MESSAGE_CHANGED","recordedAt":"%s","refs":%s}]}
                """.formatted(
                        fact.get("entry_id"),
                        ((Timestamp) Objects.requireNonNull(fact.get("recorded_at"))).toInstant(),
                        fact.get("refs")));
        assertThat(told).containsExactly(end);
        assertThat(slackText(stored)).isNull();
        assertThat(slackText(first)).isEqualTo("Words of the first message");
    }

    /** What the session of the owner is told, in order. */
    private List<String> tellTheOwnersSession() {
        String address = "personal:" + workspace.getId() + "/" + ownerAccount;
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO session (address, workspace_id, account_id, state, created_at)"
                                + " VALUES (?, ?, ?, 'OPEN', now())",
                        address,
                        workspace.getId(),
                        ownerAccount);
        var told = new ArrayList<String>();
        doAnswer(call -> {
                    var input = call.<JsonNode>getArgument(5).required("body");
                    assertThat(call.<String>getArgument(2)).isEqualTo("session:" + address);
                    told.add(input.required("kind").asString() + " "
                            + input.required("from").asString() + " " + input.required("items"));
                    return mapper.readTree("{\"ok\":true,\"value\":{\"position\":1}}");
                })
                .when(beans.getBean(RuntimeClient.class))
                .post(eq("event"), anyLong(), anyString(), anyString(), anyString(), any());
        return told;
    }

    @Test
    void shouldEraseAgainASlackChannelThatARestoreBroughtBack() throws Exception {
        fixtureRows.update(
                "INSERT INTO slack.channel (workspace_id, server_id, connection_id, slack_team_id, slack_channel_id, consent_state, created_at)"
                        + " VALUES (?, ?, ?, 'T-restore', 'C-erased', 'ACTIVE', '2025-12-31T00:00:00Z')",
                workspace.getId(),
                WorkFixtures.slackServer(workspace.getId()),
                WorkFixtures.active(workspace.getId(), ThreadEvents.THREAD));
        // A session could look at a channel that had consent, so the erasure also covers the looks still open after it.
        fixtureRows.update(
                "INSERT INTO slack.channel_consent_event (workspace_id, slack_channel_id, to_state, created_at)"
                        + " VALUES (?, 'C-erased', 'ACTIVE', '2025-12-31T00:00:00Z')",
                workspace.getId());
        long kept = slackMessage("1700000003.000300", "Words in a channel that is later erased");
        fixtureRows.update("UPDATE slack.message SET slack_channel_id = 'C-erased' WHERE id = ?", kept);
        new SlackThreadTestSupport(jdbc)
                .seedThread(workspace.getId(), "C-erased", "1700000003.000300", "1700000003.000300", 1, "{}");
        var backup = Backup.of(jdbc, workspace.getId());
        // The admin's revoke: the same erasure that Slack's channel_deleted runs.
        channelErasure.erase(workspace.getId(), "C-erased", Instant.now());
        assertThat(slackRows("C-erased")).isZero();
        String recorded =
                Objects.requireNonNull(fixtureRows.queryForObject("""
                SELECT refs::text FROM privacy_journal
                WHERE kind = 'SLACK_CHANNEL_ERASED' AND refs->>'workspaceId' = ? AND refs->>'channelId' = 'C-erased'
                """, String.class, Long.toString(workspace.getId())));
        assertThat(mapper.readTree(recorded).path("collected").booleanValue()).isTrue();

        backup.restore();
        assertThat(slackRows("C-erased"))
                .as("the restore brought the channel's messages back")
                .isOne();
        assertThat(slackThreads("C-erased")).isOne();
        assertThat(consent("C-erased")).isEqualTo("ACTIVE");

        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"SLACK_CHANNEL_ERASED","refs":%s}]}
                """.formatted(recorded);
        recover(manifest);

        assertThat(slackRows("C-erased")).isZero();
        assertThat(slackThreads("C-erased")).isZero();
        assertThat(consent("C-erased")).isEqualTo("REVOKED");
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(slackRows("C-erased")).isZero();
    }

    /** Slack deleted the channel days before Hephaestus heard of it. A Mentor could look at the stored words until then. */
    @Test
    void shouldEndAgainWhatASessionSaidAfterSlackDeletedTheChannel() throws Exception {
        fixtureRows.update(
                "INSERT INTO slack.channel (workspace_id, server_id, connection_id, slack_team_id, slack_channel_id, consent_state, created_at)"
                        + " VALUES (?, ?, ?, 'T-restore', 'C-erased', 'ACTIVE', '2025-12-31T00:00:00Z')",
                workspace.getId(),
                WorkFixtures.slackServer(workspace.getId()),
                WorkFixtures.active(workspace.getId(), ThreadEvents.THREAD));
        fixtureRows.update(
                "INSERT INTO slack.channel_consent_event (workspace_id, slack_channel_id, to_state, created_at)"
                        + " VALUES (?, 'C-erased', 'ACTIVE', '2025-12-31T00:00:00Z')",
                workspace.getId());
        long stored = slackMessage("1700000003.000300", "Words still stored after the deletion in Slack");
        fixtureRows.update("UPDATE slack.message SET slack_channel_id = 'C-erased' WHERE id = ?", stored);
        var sessions = new SessionStores(beans.getBean(RuntimeClient.class), mapper);
        Instant deletedInSlack = Instant.parse("2026-01-02T00:00:00Z");
        Instant looked = Instant.parse("2026-01-03T00:00:00Z");
        sessions.saidAfterALook(workspace.getId(), ownerAccount, looked);
        var backup = Backup.of(jdbc, workspace.getId());

        channelErasure.erase(workspace.getId(), "C-erased", deletedInSlack);

        assertThat(sessions.of(workspace.getId(), ownerAccount)).containsExactly(SessionStores.UNRELATED);
        String recorded =
                Objects.requireNonNull(fixtureRows.queryForObject("""
                SELECT refs::text FROM privacy_journal
                WHERE kind = 'SLACK_CHANNEL_ERASED' AND refs->>'workspaceId' = ? AND refs->>'channelId' = 'C-erased'
                """, String.class, Long.toString(workspace.getId())));
        Instant through = mapper.treeToValue(mapper.readTree(recorded).get("copiesErasedThrough"), Instant.class);
        assertThat(through).isAfter(looked);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-03T01:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"SLACK_CHANNEL_ERASED","refs":%s}]}
                """.formatted(recorded);

        backup.restore();
        sessions.saidAfterALook(workspace.getId(), ownerAccount, looked);
        recover(manifest);

        assertThat(slackRows("C-erased")).isZero();
        assertThat(sessions.of(workspace.getId(), ownerAccount)).containsExactly(SessionStores.UNRELATED);

        // Nothing shows the channel after the recorded end, so the same replay leaves what a later look brought.
        sessions.saidAfterALook(workspace.getId(), ownerAccount, through.plusSeconds(1));
        recover(manifest);

        assertThat(sessions.of(workspace.getId(), ownerAccount))
                .containsExactly(SessionStores.REPEATED, SessionStores.UNRELATED);
    }

    @Test
    void shouldPreserveTheNewConsentPeriodWhenTheSameChannelErasureReplays() throws Exception {
        fixtureRows.update(
                """
                INSERT INTO slack.channel
                    (workspace_id, server_id, connection_id, slack_team_id, slack_channel_id, consent_state, created_at)
                VALUES (?, ?, ?, 'T-restore', 'C-erased', 'ACTIVE', '2025-12-31T00:00:00Z')
                """,
                workspace.getId(),
                WorkFixtures.slackServer(workspace.getId()),
                WorkFixtures.active(workspace.getId(), ThreadEvents.THREAD));
        long earlier = slackMessage("1700000003.000300", "Earlier consent");
        fixtureRows.update("UPDATE slack.message SET slack_channel_id = 'C-erased' WHERE id = ?", earlier);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"SLACK_CHANNEL_ERASED","refs":{"workspaceId":%d,"channelId":"C-erased","erasedAt":"2026-01-02T00:00:00Z"}}]}
                """.formatted(workspace.getId());

        recover(manifest);
        assertThat(consent("C-erased")).isEqualTo("REVOKED");
        assertThat(slackRows("C-erased")).isZero();

        // Re-adding a channel reuses its row and records a new PENDING transition.
        fixtureRows.update("""
                INSERT INTO slack.channel_consent_event
                    (workspace_id, slack_channel_id, from_state, to_state, created_at)
                VALUES (?, 'C-erased', 'REVOKED', 'PENDING', '2026-01-03T00:00:00Z')
                """, workspace.getId());
        fixtureRows.update("""
                UPDATE slack.channel SET consent_state = 'ACTIVE'
                WHERE workspace_id = ? AND slack_channel_id = 'C-erased'
                """, workspace.getId());
        long later = slackMessage("1767484800.000001", "New consent");
        fixtureRows.update("UPDATE slack.message SET slack_channel_id = 'C-erased' WHERE id = ?", later);
        new SlackThreadTestSupport(jdbc)
                .seedThread(workspace.getId(), "C-erased", "1767484800.000001", "1767484800.000001", 1, "{}");

        recover(manifest);

        assertThat(consent("C-erased")).isEqualTo("ACTIVE");
        assertThat(slackText(later)).isEqualTo("New consent");
        assertThat(slackThreads("C-erased")).isOne();
    }

    private long slackThreads(String channelId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM slack.thread WHERE workspace_id = ? AND slack_channel_id = ?",
                Long.class,
                workspace.getId(),
                channelId));
    }

    private @Nullable String consent(String channelId) {
        return fixtureRows.queryForObject(
                "SELECT consent_state FROM slack.channel WHERE workspace_id = ? AND slack_channel_id = ?",
                String.class,
                workspace.getId(),
                channelId);
    }

    private long slackRows(String channelId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM slack.message WHERE workspace_id = ? AND slack_channel_id = ?",
                Long.class,
                workspace.getId(),
                channelId));
    }

    @Test
    void shouldRecordEachReplayedFactAndReplayNoneAfterTheRecoveryCompleted() throws Exception {
        long message = slackMessage("1700000101.000100", "Words that their author deleted in Slack");
        UUID entry = UUID.randomUUID();
        Instant recordedAt = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MICROS);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"entryId":"%s","kind":"SLACK_MESSAGE_CHANGED","recordedAt":"%s",
                  "refs":{"workspaceId":%d,"messageId":%d,"change":"DELETED"}}]}
                """.formatted(entry, recordedAt, workspace.getId(), message);

        recover(manifest);

        assertThat(slackText(message)).isNull();
        assertThat(fixtureRows.queryForList(
                        "SELECT kind || ' ' || (recorded_at = ?) || ' ' || (refs ->> 'messageId')"
                                + " FROM privacy_journal WHERE entry_id = ?",
                        String.class,
                        Timestamp.from(recordedAt),
                        entry))
                .as("the replay record keeps the fact's entry ID, so a later restore finds it")
                .containsExactly("SLACK_MESSAGE_CHANGED true " + message);
        assertThat(fixtureRows.queryForList(
                        "SELECT shipped_at IS NOT NULL FROM privacy_journal WHERE entry_id = ?", Boolean.class, entry))
                .as("the fact's object exists: a second write under its key with other bytes would never succeed")
                .containsExactly(true);

        // Words that arrive after the recovery completed are not the erased ones: a restart replays nothing.
        fixtureRows.update(
                "UPDATE slack.message SET text = 'Written after the recovery', deleted_at = NULL WHERE id = ?",
                message);
        recover(manifest);
        assertThat(slackText(message)).isEqualTo("Written after the recovery");
    }

    @Test
    void shouldReplayAHandFactWithTheSameReferencesAfterALaterRecoveryPoint() throws Exception {
        long message = slackMessage("1700000104.000100", "Words that their author deleted in Slack");
        String manifest = """
                {"version":1,"restorePoint":"%s","noLaterFacts":false,"facts":[
                 {"kind":"SLACK_MESSAGE_CHANGED","refs":{"workspaceId":%d,"messageId":%d,"change":"DELETED"}}]}
                """;
        recover(manifest.formatted("2026-01-01T00:00:00Z", workspace.getId(), message));
        assertThat(slackText(message)).isNull();

        // The message holds words again, and its author deletes them again before a later backup.
        fixtureRows.update("UPDATE slack.message SET text = 'Later words', deleted_at = NULL WHERE id = ?", message);
        recover(manifest.formatted("2026-01-02T00:00:00Z", workspace.getId(), message));

        assertThat(slackText(message))
                .as("the same references after a later recovery point are a new fact, not the replayed one")
                .isNull();
    }

    @Test
    void shouldReplayNoFactThatJournalRetentionPrunedBeforeTheRestoredBackup() throws Exception {
        PostgreSQLTestContainer.ownerJdbc()
                .update("""
                INSERT INTO privacy_journal_prune_floor(id, pruned_before) VALUES (1, ?)
                ON CONFLICT (id) DO UPDATE
                SET pruned_before = GREATEST(privacy_journal_prune_floor.pruned_before, EXCLUDED.pruned_before)
                """, Timestamp.from(Instant.now().minus(Duration.ofHours(1))));
        Instant floor = Objects.requireNonNull(fixtureRows.queryForObject(
                        "SELECT pruned_before FROM privacy_journal_prune_floor WHERE id = 1", Timestamp.class))
                .toInstant();
        long pruned = slackMessage("1700000102.000100", "The backup already holds this erasure");
        long lost = slackMessage("1700000103.000100", "The restore undid this erasure");

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"SLACK_MESSAGE_CHANGED","recordedAt":"%s",
                  "refs":{"workspaceId":%d,"messageId":%d,"change":"DELETED"}},
                 {"kind":"SLACK_MESSAGE_CHANGED","recordedAt":"%s",
                  "refs":{"workspaceId":%d,"messageId":%d,"change":"DELETED"}}]}
                """.formatted(floor.minusSeconds(1), workspace.getId(), pruned, floor, workspace.getId(), lost));

        assertThat(slackText(pruned))
                .as("a fact below the boundary was pruned before the backup, which holds its effect")
                .isEqualTo("The backup already holds this erasure");
        assertThat(slackText(lost)).isNull();
    }

    private long slackMessage(String ts, String text) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO slack.message (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_ts, text,"
                        + " ingested_at) VALUES (?, (SELECT connection_id FROM slack.channel WHERE workspace_id = ?"
                        + " AND slack_channel_id = 'C-restore'), 'T-restore', 'C-restore', ?, ?, now()) RETURNING id",
                Long.class,
                workspace.getId(),
                workspace.getId(),
                ts,
                text));
    }

    private @Nullable String slackText(long messageId) {
        return fixtureRows.queryForObject("SELECT text FROM slack.message WHERE id = ?", String.class, messageId);
    }

    @Test
    void shouldEraseAgainAnOutlineCollectionThatARestoreBroughtBack() throws Exception {
        long outlineId = outlineConnection();
        String collectionId = UUID.randomUUID().toString();
        // A sibling collection of the same connection, which the erase leaves alone.
        String siblingId = UUID.randomUUID().toString();
        mirror(outlineId, collectionId, "decision-record");
        mirror(outlineId, siblingId, "runbook");
        var backup = Backup.of(jdbc, workspace.getId());
        // The admin's erase: the registration and every mirrored document go.
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                    outlineErasure.eraseCollection(workspace.getId(), outlineId, collectionId);
                    outlineCollections
                            .findByWorkspaceIdAndConnectionIdAndCollectionId(workspace.getId(), outlineId, collectionId)
                            .ifPresent(outlineCollections::delete);
                }));

        backup.restore();
        assertThat(mirrored(collectionId))
                .as("the restore brought the documents back")
                .isOne();

        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"COLLECTION_ERASED","refs":{"workspaceId":%d,"connectionId":%d,"collectionId":"%s"}}]}
                """.formatted(workspace.getId(), outlineId, collectionId);
        recover(manifest);

        assertThat(mirrored(collectionId)).isZero();
        assertThat(mirrored(siblingId))
                .as("the sibling collection keeps its documents")
                .isOne();
        OrganizationJobs.workspace(workspace.getId()).run(() -> {
            assertThat(outlineCollections.findByWorkspaceIdAndConnectionIdAndCollectionId(
                            workspace.getId(), outlineId, siblingId))
                    .isPresent();
            assertThat(outlineCollections.findByWorkspaceIdAndConnectionIdAndCollectionId(
                            workspace.getId(), outlineId, collectionId))
                    .as("the collection is no longer registered, so no sync mirrors it again")
                    .isEmpty();
        });
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(mirrored(collectionId)).isZero();
    }

    @Test
    void shouldKeepTheOtherTeamsRefusalWhenReplayingASlackIdentityErasureTwice() throws Exception {
        var administrator = persistAccount("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        accounts.saveAndFlush(administrator);
        long slackServer = Objects.requireNonNull(identityProviders
                .saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"))
                .getId());
        long workspaceId = workspace.getId();
        fixtureRows.update("""
                INSERT INTO slack.participant_consent(workspace_id,slack_team_id,slack_user_id,ingestion_opted_out)
                VALUES (?,'TA','U1',true), (?,'TB','U1',true)
                """, workspaceId, workspaceId);
        var backup = Backup.of(jdbc, workspaceId);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,
                 "administratorAccountIds":{"ORG_ID":%d},"facts":[{"kind":"PERSON_ERASED","refs":{"externalCopiesRemoved":false,
                 "identities":[{"providerType":"SLACK","serverId":%d,"teamId":"TA","subject":"U1"}]}}]}
                """.formatted(administrator.getId(), slackServer);

        for (int attempt = 0; attempt < 2; attempt++) {
            // Restore the rows and the journal so the second run must apply the fact again.
            backup.restore();
            recover(manifest);
            assertThat(fixtureRows.queryForMap("""
                    SELECT slack_team_id, ingestion_opted_out FROM slack.participant_consent
                    WHERE workspace_id=? AND slack_user_id='U1'
                    """, workspaceId))
                    .containsEntry("slack_team_id", "TB")
                    .containsEntry("ingestion_opted_out", true);
        }
    }

    /** Row 30: the opt-out, and what the live opt-out erases of a person whom the restored identity link names. */
    @Test
    void shouldWithdrawAgainASlackParticipantWhoseWordsARestoreBroughtBack() throws Exception {
        long linked = slackAccount("U-opted-out");
        slackMessageBy("1700000201.000100", "U-opted-out", "Words of a participant who opted out");
        slackMessageBy("1700000202.000100", "U-staying", "Words of a participant who stays");
        slackMessageBy("1700000204.000100", "U-also-opted-out", "Words of a second participant who opted out");
        long waiting = waitingSlackEventBy("T-restore", "U-opted-out");
        long stayingWaiting = waitingSlackEventBy("T-restore", "U-staying");
        long otherTeam = waitingSlackEventBy("T-other", "U-opted-out");
        long thread = slackThread("1700000203." + System.nanoTime() % 1_000_000, linked);
        var conversation = SlackThreadTestSupport.seedThreadCheck(
                reviews,
                assignments,
                reviewItems,
                fixtureRows,
                stored,
                workspace.getId(),
                SlackThreadTestSupport.newPractice(practiceVersions, workspace, "restore-practice"),
                thread,
                linked);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"SLACK_PARTICIPANT_WITHDRAWN","refs":{"workspaceId":%d,"slackTeamId":"T-restore",
                  "slackUserIds":["U-opted-out","U-also-opted-out"],"scope":"MONITORED_CHANNELS",
                  "decidedAt":"2026-01-02T00:00:00Z"}}]}
                """.formatted(workspace.getId());
        assertThat(slackMessagesOf("U-opted-out"))
                .as("the restore brought the words back")
                .isOne();
        assertThat(responses.findById(conversation.responseId()))
                .as("the restore brought the response back")
                .isPresent();

        recover(manifest);

        assertThat(slackMessagesOf("U-opted-out")).isZero();
        assertThat(eventState(waiting)).isEqualTo("DONE/0");
        assertThat(eventState(stayingWaiting)).startsWith("QUEUED/").isNotEqualTo("QUEUED/0");
        assertThat(eventState(otherTeam)).startsWith("QUEUED/").isNotEqualTo("QUEUED/0");
        assertThat(slackMessagesOf("U-also-opted-out"))
                .as("recovery withdraws every Slack user that the fact lists")
                .isZero();
        assertThat(slackMessagesOf("U-staying")).isOne();
        assertThat(fixtureRows.queryForList(
                        "SELECT slack_user_id FROM slack.participant_consent"
                                + " WHERE workspace_id = ? AND ingestion_opted_out",
                        String.class,
                        workspace.getId()))
                .as("the opt-outs are stored again, so ingestion skips the participants")
                .containsExactlyInAnyOrder("U-opted-out", "U-also-opted-out");
        assertThat(responses.findById(conversation.responseId()))
                .as("the response by the linked account is erased, as the live opt-out erases it")
                .isEmpty();
        assertThat(checks.findById(conversation.checkId())).isEmpty();
        assertThat(threadParticipants(thread))
                .as("the thread no longer names the person")
                .doesNotContain(linked);
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(slackMessagesOf("U-opted-out")).isZero();
    }

    /** Row 29, a repository that the monitor list held. */
    @Test
    void shouldTakeAMonitoredRepositoryOffTheListAgain() throws Exception {
        long monitorId =
                monitors.findByWorkspaceId(workspace.getId()).getFirst().getId();
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"REPOSITORY_REMOVED","refs":{"workspaceId":%d,"monitorId":%d}}]}
                """.formatted(workspace.getId(), monitorId);
        assertThat(monitors.findById(monitorId))
                .as("the restore brought the monitor back")
                .isPresent();

        recover(manifest);

        assertThat(monitors.findById(monitorId)).isEmpty();
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(monitors.findById(monitorId)).isEmpty();
    }

    /**
     * Row 30 after a disconnect: the person disconnected Slack before the opt-out, so the link is disabled. The replayed
     * opt-out still erases the conversation checks about the account that holds the link. The fact has the shape that
     * an earlier release recorded, with one {@code slackUserId}.
     */
    @Test
    void shouldWithdrawAgainASlackParticipantWhoDisconnectedSlackBeforeTheOptOut() throws Exception {
        long linked = slackAccount("U-disconnected");
        fixtureRows.update("UPDATE identity SET disabled_at = now() WHERE provider_user_key = 'U-disconnected'"
                + " AND provider_team_id = 'T-restore'");
        long thread = slackThread("1700000303." + System.nanoTime() % 1_000_000, linked);
        var conversation = SlackThreadTestSupport.seedThreadCheck(
                reviews,
                assignments,
                reviewItems,
                fixtureRows,
                stored,
                workspace.getId(),
                SlackThreadTestSupport.newPractice(practiceVersions, workspace, "restore-off"),
                thread,
                linked);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"SLACK_PARTICIPANT_WITHDRAWN","refs":{"workspaceId":%d,"slackTeamId":"T-restore",
                  "slackUserIds":["U-disconnected"],"scope":"MONITORED_CHANNELS","decidedAt":"2026-01-02T00:00:00Z"}}]}
                """.formatted(workspace.getId());

        recover(manifest);

        assertThat(responses.findById(conversation.responseId())).isEmpty();
        assertThat(checks.findById(conversation.checkId())).isEmpty();
        assertThat(threadParticipants(thread)).doesNotContain(linked);
    }

    /** Row 29, the kept work of a repository that the workspace's scope excludes. */
    @Test
    void shouldRemoveAgainTheKeptWorkOfAnExcludedRepository() throws Exception {
        long repositoryId = above(JournalIdSequence.TOOL_ROW);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"REPOSITORY_REMOVED","refs":{"workspaceId":%d,"repositoryId":%d}}]}
                """.formatted(workspace.getId(), repositoryId);

        recover(manifest);

        assertThat(withdrawals(repositoryId))
                .as("the workspace withdraws what it kept of the repository, as the live removal does")
                .isNotEmpty();
    }

    /** Row 29, a repository that another workspace monitors too: only the remover's index item goes. */
    @Test
    void shouldUnindexARepositoryOnlyForTheWorkspaceThatRemovedItWhenAnotherWorkspaceMonitorsItToo() throws Exception {
        var removing = gitLabWorkspace();
        var keeping = gitLabWorkspace();
        var repository = gitLabProject(removing.getAccountLogin() + "/shared-" + System.nanoTime());
        long removingMonitor = monitorAndIndex(removing, repository);
        monitorAndIndex(keeping, repository);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"REPOSITORY_REMOVED","refs":{"workspaceId":%d,"monitorId":%d}}]}
                """.formatted(removing.getId(), removingMonitor);
        assertThat(repositoryItemActive(removing, repository)).isTrue();
        assertThat(repositoryItemActive(keeping, repository)).isTrue();

        recover(manifest);

        assertThat(repositoryItemActive(removing, repository))
                .as("the workspace that removed the repository holds no indexed work of it")
                .isFalse();
        assertThat(repositoryItemActive(keeping, repository))
                .as("the other workspace keeps its own")
                .isTrue();
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(repositoryItemActive(keeping, repository)).isTrue();
    }

    /** Row 29, the kept work of a GitLab project that the restore holds no stop for. */
    @Test
    void shouldStopAndRemoveAgainAGitLabProjectThatTheRestoreHoldsNoStopFor() throws Exception {
        var gitLabWorkspace = gitLabWorkspace();
        var gitLab = gitLabProject(gitLabWorkspace.getAccountLogin() + "/restored-project");
        connectProject(gitLabWorkspace, gitLab);
        UUID receipt = UUID.randomUUID();
        String manifest = stoppedProjectRemoved(
                receipt, gitLabWorkspace, gitLab.id(), gitLab.nativeId(), above(JournalIdSequence.ITEM));
        assertThat(gitLabStops(gitLabWorkspace).excludes(gitLab.nativeId())).isFalse();

        recover(manifest);

        assertThat(gitLabStops(gitLabWorkspace).excludes(gitLab.nativeId()))
                .as("the project is stopped, so a sync does not add it again")
                .isTrue();
        assertThat(gitLabStops(gitLabWorkspace).receipt(gitLab.nativeId()))
                .as("the removal spent the receipt")
                .isEmpty();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        gitLabWorkspace.getId(),
                        WorkspaceTestFixtures.sourceId(gitLabWorkspace.getId()),
                        gitLab.nativeId()))
                .isEmpty();
        assertThat(projects.findById(gitLab.id())).isEmpty();
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(gitLabStops(gitLabWorkspace).excludes(gitLab.nativeId())).isTrue();
    }

    @Test
    void shouldReplayARemovalOnlyForItsOwnGroupWhenAnotherGroupReadsTheProject() throws Exception {
        var restored = gitLabWorkspace();
        long workspaceId = restored.getId();
        long owner = gitLabStops(restored).connectionId();
        var other = new Connection(workspaceId, IntegrationKind.GITLAB, new GitLabConfig(GITLAB_URL, 73L, null));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        long peer = connections.saveAndFlush(other).getId();
        var project = gitLabProject(restored.getAccountLogin() + "/shared-project");
        long monitor = StoredWorkFixtures.connect(jdbc, workspaceId, owner, project);
        syncTargets.reconcileSyncTargetIdentity(monitor, project.nativeId(), project.path());
        long item = items.findNative(
                        workspaceId,
                        project.serverId(),
                        new ItemKind(ItemKind.GITLAB_PROJECT),
                        Long.toString(project.nativeId()))
                .orElseThrow();
        assertThat(project.select(workspaceId, peer).itemId())
                .as("one item for the project, and two connections that read it")
                .isEqualTo(item);
        UUID receipt = UUID.randomUUID();

        // A fact of an earlier release names no connection. No item, or an item that both groups read, does not name it
        // either, and a later reader listing could make the restored monitor usable again.
        for (long named : new long[] {above(JournalIdSequence.ITEM), item}) {
            String ambiguous = stoppedProjectRemoved(receipt, restored, project.id(), project.nativeId(), named);
            assertThatThrownBy(() -> recover(ambiguous)).hasStackTraceContaining("ERASURE_INCOMPLETE");
            assertThat(connectedProjects.findById(monitor)).isPresent();
            assertThat(readersOf(workspaceId, item)).containsExactlyInAnyOrder(owner, peer);
        }

        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"entryId":"%s","kind":"REPOSITORY_REMOVED",
                  "refs":{"workspaceId":%d,"repositoryId":%d,"itemId":%d,"nativeId":%d,"connectionId":%d}}]}
                """.formatted(receipt, workspaceId, project.id(), item, project.nativeId(), owner);
        for (int attempt = 0; attempt < 2; attempt++) {
            var events = recovering(manifest);
            assertThat(completionValue(events, "person_data.recovery.repository_stops.skipped"))
                    .isEqualTo(0);
            assertThat(connectedProjects.findById(monitor)).isEmpty();
            assertThat(OrganizationJobs.workspace(workspaceId)
                            .call(() ->
                                    stops.find(workspaceId, owner).orElseThrow().excludes(project.nativeId())))
                    .isTrue();
            assertThat(OrganizationJobs.workspace(workspaceId)
                            .call(() -> items.find(workspaceId, item))
                            .orElseThrow()
                            .removed())
                    .isFalse();
            assertThat(readersOf(workspaceId, item)).containsExactly(peer);
            assertThat(stoppedProjects(workspaceId, peer)).isEmpty();
        }
    }

    /** Row 29, a GitLab project that the backup lacks: the fact's native ID writes the stop again. */
    @Test
    void shouldStopAGitLabProjectFromTheFactWhenTheBackupHoldsNoRepositoryRow() throws Exception {
        var gitLabWorkspace = gitLabWorkspace();
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        long absentRepository = above(JournalIdSequence.TOOL_ROW);
        String manifest = stoppedProjectRemoved(
                UUID.randomUUID(), gitLabWorkspace, absentRepository, nativeId, above(JournalIdSequence.ITEM));
        assertThat(projects.findById(absentRepository)).isEmpty();
        assertThat(gitLabStops(gitLabWorkspace).excludes(nativeId)).isFalse();

        recover(manifest);

        assertThat(gitLabStops(gitLabWorkspace).excludes(nativeId))
                .as("the stop is written again, so the next group sync skips the project")
                .isTrue();
        assertThat(gitLabStops(gitLabWorkspace).receipt(nativeId)).isEmpty();
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(gitLabStops(gitLabWorkspace).excludes(nativeId)).isTrue();
    }

    /** Row 29, a workspace that disconnected after it stopped the project: recovery replays the disconnect first. */
    @Test
    void shouldStopAGitLabProjectAgainWhenTheWorkspaceDisconnectedAfterTheStop() throws Exception {
        var gitLabWorkspace = gitLabWorkspace();
        long workspaceId = gitLabWorkspace.getId();
        long connectionId = gitLabStops(gitLabWorkspace).connectionId();
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"entryId":"%1$s","kind":"REPOSITORY_REMOVED",
                  "refs":{"workspaceId":%2$d,"repositoryId":%3$d,"itemId":%4$d,"nativeId":%5$d,"connectionId":%6$d}},
                 {"kind":"CONNECTION_ERASED","refs":{"workspaceId":%2$d,"connectionId":%6$d}}]}
                """.formatted(
                        UUID.randomUUID(),
                        workspaceId,
                        above(JournalIdSequence.TOOL_ROW),
                        above(JournalIdSequence.ITEM),
                        nativeId,
                        connectionId);

        var events = recovering(manifest);

        assertThat(completionValue(events, "person_data.recovery.repository_stops.skipped"))
                .isEqualTo(0);
        assertThat(stopsOf(workspaceId)).as("the workspace is disconnected").isEmpty();
        assertThat(stoppedProjects(workspaceId, connectionId))
                .as("the project stays stopped on its server, so a later connection does not follow it")
                .containsExactly(Map.of("native_id", nativeId, "spent", true));
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(stoppedProjects(workspaceId, connectionId))
                .containsExactly(Map.of("native_id", nativeId, "spent", true));
    }

    /** Row 29, a fact of an earlier release names no connection, and a disconnect leaves none that is active. */
    @Test
    void shouldCountAStopWhoseServerNeitherTheFactNorAnActiveConnectionNames() throws Exception {
        var gitLabWorkspace = gitLabWorkspace();
        long connectionId = gitLabStops(gitLabWorkspace).connectionId();
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"entryId":"%1$s","kind":"REPOSITORY_REMOVED",
                  "refs":{"workspaceId":%2$d,"repositoryId":%3$d,"itemId":%4$d,"nativeId":987654321}},
                 {"kind":"CONNECTION_ERASED","refs":{"workspaceId":%2$d,"connectionId":%5$d}}]}
                """.formatted(
                        UUID.randomUUID(),
                        gitLabWorkspace.getId(),
                        above(JournalIdSequence.TOOL_ROW),
                        above(JournalIdSequence.ITEM),
                        connectionId);

        var events = recovering(manifest);

        assertThat(completionValue(events, "person_data.recovery.repository_stops.skipped"))
                .isEqualTo(1);
        assertThat(completionValue(events, "person_data.recovery.status")).isEqualTo("COMPLETED");
    }

    /** Row 29, a fact of an earlier release names no native ID: recovery counts the stop that it cannot write. */
    @Test
    void shouldCountAStopThatAFactWithoutANativeIdAndNoRepositoryRowCannotWrite() throws Exception {
        var gitLabWorkspace = gitLabWorkspace();
        long absentRepository = above(JournalIdSequence.TOOL_ROW);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"entryId":"%s","kind":"REPOSITORY_REMOVED",
                  "refs":{"workspaceId":%d,"repositoryId":%d,"itemId":%d}}]}
                """.formatted(
                        UUID.randomUUID(), gitLabWorkspace.getId(), absentRepository, above(JournalIdSequence.ITEM));

        var events = recovering(manifest);

        assertThat(completionValue(events, "person_data.recovery.repository_stops.skipped"))
                .as("an operator reads the count and stops the project by hand")
                .isEqualTo(1);
        assertThat(completionValue(events, "person_data.recovery.status")).isEqualTo("COMPLETED");
    }

    /** Row 24: a person who left stays out. */
    @Test
    void shouldKeepAPersonOutWhoLeftTheWorkspaceThemselves() throws Exception {
        long leaver = member();
        String manifest = membershipEnded(leaver, "\"endedBy\":\"PERSON\",");

        recover(manifest);

        assertThat(membership(leaver))
                .containsEntry("role_source", "PERSON")
                .extractingByKey("left_at")
                .as("the membership ended, and provider sync does not add the person again")
                .isNotNull();
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(membership(leaver)).containsEntry("role_source", "PERSON");
    }

    /** Row 25: a provider departure ends the membership, and a later provider rejoin still works. */
    @Test
    void shouldEndAProviderDepartureAndLetTheProviderAddThePersonAgain() throws Exception {
        long departed = member();
        long removedByAdministrator = member();

        recover(membershipEnded(departed, "\"endedBy\":\"PROVIDER\","));
        recover(membershipEnded(removedByAdministrator, "\"endedBy\":\"ADMIN\","));

        for (long account : List.of(departed, removedByAdministrator)) {
            assertThat(membership(account))
                    .containsEntry("role_source", "PROVIDER")
                    .extractingByKey("left_at")
                    .isNotNull();
        }
    }

    /** #7445: the choice from after the backup counts, although the restored account holds the earlier one. */
    @Test
    void shouldKeepTheNarrowerAiChoiceThatAPersonMadeAfterTheBackup(
            @Autowired AccountDirectory directory, @Autowired AccountDirectoryService exports) throws Exception {
        long refused = member();
        long answeredLater = member();
        long firstRefusal = member();
        long firstInHouse = member();
        long cloudThenInHouse = member();
        long inHouseThenRefused = member();
        long refusedBefore = member();
        // Only an active account chooses how Hephaestus may use AI.
        fixtureRows.update(
                "UPDATE account SET status = 'ACTIVE' WHERE id IN (?, ?, ?, ?, ?, ?, ?)",
                refused,
                answeredLater,
                firstRefusal,
                firstInHouse,
                cloudThenInHouse,
                inHouseThenRefused,
                refusedBefore);
        Instant backedUpAt = Instant.now().minus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MICROS);
        Instant laterAnswer = Instant.now().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MICROS);
        restoreAiChoice(refused, AiChoice.CLOUD, backedUpAt);
        restoreAiChoice(answeredLater, AiChoice.CLOUD, backedUpAt);
        restoreAiChoice(refusedBefore, AiChoice.NO_AI, backedUpAt);
        long mark = journalMark();
        directory.setAiChoice(refused, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        directory.setAiChoice(refused, AiChoice.NO_AI, "2026-12-24");
        directory.setAiChoice(answeredLater, AiChoice.NO_AI, "2026-12-23");
        directory.setAiChoice(firstRefusal, AiChoice.NO_AI, "2026-12-23");
        directory.setAiChoice(firstInHouse, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        directory.setAiChoice(cloudThenInHouse, AiChoice.CLOUD, "2026-12-23");
        directory.setAiChoice(cloudThenInHouse, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        directory.setAiChoice(inHouseThenRefused, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        directory.setAiChoice(inHouseThenRefused, AiChoice.NO_AI, "2026-12-23");
        directory.setAiChoice(refusedBefore, AiChoice.CLOUD, "2026-12-23");
        directory.setAiChoice(refusedBefore, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        Instant refusedAt = accountReads.find(refused).orElseThrow().aiChoiceAt();
        Instant firstInHouseAt = accountReads.find(firstInHouse).orElseThrow().aiChoiceAt();
        Instant cloudThenInHouseAt =
                accountReads.find(cloudThenInHouse).orElseThrow().aiChoiceAt();
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[%s]}
                """.formatted(aiChoiceFacts(mark));

        restoreJournal(mark);
        restoreAiChoice(refused, AiChoice.CLOUD, backedUpAt);
        restoreAiChoice(answeredLater, AiChoice.CLOUD, laterAnswer);
        restoreAiChoice(refusedBefore, AiChoice.NO_AI, backedUpAt);
        fixtureRows.update(
                "UPDATE account SET ai_choice = NULL, ai_choice_at = NULL, ai_choice_wording = NULL WHERE id IN (?, ?, ?, ?)",
                firstRefusal,
                firstInHouse,
                cloudThenInHouse,
                inHouseThenRefused);
        recover(manifest);

        assertThat(accountReads.find(refused).orElseThrow())
                .extracting(People.AccountView::aiChoice, People.AccountView::aiChoiceAt)
                .containsExactly(AiChoice.NO_AI, refusedAt);
        assertThat(Objects.requireNonNull(exports.choice(refused)).wordingVersion())
                .as("the wording that the person saw with the repeated choice")
                .isEqualTo("2026-12-24");
        assertThat(accountReads.find(answeredLater).orElseThrow())
                .as("the restored database holds a later answer than the fact")
                .extracting(People.AccountView::aiChoice, People.AccountView::aiChoiceAt)
                .containsExactly(AiChoice.CLOUD, laterAnswer);
        assertThat(accountReads.find(firstRefusal).orElseThrow().aiChoice())
                .as("a first answer, which the restored account does not hold")
                .isEqualTo(AiChoice.NO_AI);
        assertThat(accountReads.find(firstInHouse).orElseThrow())
                .as("without the answer, a board review could use a model that is not In-house")
                .extracting(People.AccountView::aiChoice, People.AccountView::aiChoiceAt)
                .containsExactly(AiChoice.IN_HOUSE_ONLY, firstInHouseAt);
        assertThat(accountReads.find(cloudThenInHouse).orElseThrow())
                .extracting(People.AccountView::aiChoice, People.AccountView::aiChoiceAt)
                .containsExactly(AiChoice.IN_HOUSE_ONLY, cloudThenInHouseAt);
        assertThat(accountReads.find(inHouseThenRefused).orElseThrow().aiChoice())
                .as("the last of two facts for an account without an answer")
                .isEqualTo(AiChoice.NO_AI);
        assertThat(accountReads.find(refusedBefore).orElseThrow())
                .as("In-house never replaces No AI")
                .extracting(People.AccountView::aiChoice, People.AccountView::aiChoiceAt)
                .containsExactly(AiChoice.NO_AI, backedUpAt);
    }

    /**
     * A roster names a person before their first sign-in. The person then links that identity to the account they use, and
     * the backup holds the two accounts still apart.
     */
    @ParameterizedTest(name = "the used account is in the backup: {0}, the choice came before the link: {1}")
    @CsvSource({"true, false", "false, false", "true, true", "false, true"})
    void shouldKeepTheChoiceForTheWorkOfAnIdentityThatWasLinkedAfterTheBackup(
            boolean usedBeforeTheBackup,
            boolean chosenBeforeTheLink,
            @Autowired AccountDirectory directory,
            @Autowired ScmCaptureConsent consent)
            throws Exception {
        var developer = persistUser("restore-linked-" + System.nanoTime());
        ensureMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);
        long unclaimed = accountId(developer);
        long used = Objects.requireNonNull(persistAccount("Developer").getId());
        var backup = AccountBackup.of(this, usedBeforeTheBackup ? List.of(unclaimed, used) : List.of(unclaimed));
        long mark = journalMark();
        if (chosenBeforeTheLink) directory.setAiChoice(used, AiChoice.NO_AI, "2026-12-24");
        absorption.absorbUnclaimed(verifiedClaim(used, unclaimed, identityOf(developer)));
        if (!chosenBeforeTheLink) directory.setAiChoice(used, AiChoice.NO_AI, "2026-12-24");
        assertThat(admits(consent, developer)).as("before the restore").isFalse();
        String manifest = manifestAfter(mark);

        backup.restore(this, List.of(unclaimed, used));
        assertThat(admits(consent, developer))
                .as("the restored database alone does not know the choice")
                .isTrue();
        recover(manifest);

        assertThat(admits(consent, developer)).as("after the recovery").isFalse();
    }

    /** The restore lost the whole account, and the next member sync files the person as someone it never saw. */
    @Test
    void shouldKeepTheChoiceOfAPersonWhoseAccountIsNewerThanTheBackup(
            @Autowired AccountDirectory directory,
            @Autowired ScmCaptureConsent consent,
            @Autowired AccountReferenceService references)
            throws Exception {
        var backup = AccountBackup.of(this, List.of());
        var developer = persistUser("restore-new-" + System.nanoTime());
        ensureMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);
        long account = accountId(developer);
        fixtureRows.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", account);
        long mark = journalMark();
        directory.setAiChoice(account, AiChoice.NO_AI, "2026-12-24");
        assertThat(admits(consent, developer)).as("before the restore").isFalse();
        String manifest = manifestAfter(mark);

        backup.restore(this, List.of(account));
        recover(manifest);
        ensureMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);

        assertThat(admits(consent, developer))
                .as("after the recovery and the next member sync")
                .isFalse();
        long again = accountId(developer);
        var member = Objects.requireNonNull(
                references.references(workspace.getId(), List.of(again)).get(again));
        assertThat(member.displayName())
                .as("a fact names nobody, so the member sync names the account that the recovery made")
                .isEqualTo(developer.getName());
        assertThat(member.identities())
                .extracting(profile -> ((ProviderReference.Visible) profile.reference()).title())
                .containsExactly(developer.getName());
    }

    @Test
    void shouldEraseAPersonAgainWhoseIdentityWasLinkedAfterTheBackup(@Autowired ScmCaptureConsent consent)
            throws Exception {
        var developer = persistUser("restore-erased-" + System.nanoTime());
        ensureMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);
        // The backup holds the unclaimed account of the roster. The fact names the account that the person used.
        assertThat(accountId(developer)).isPositive();
        long used = Objects.requireNonNull(persistAccount("Developer").getId());

        var named = restoredCase(List.of(identityOf(developer)));
        var unrelated = restoredCase(List.of());
        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","recordedAt":"%s","refs":{"accountId":%d,"externalCopiesRemoved":false,
                  "identities":[{"providerType":"GITHUB","serverId":%d,"subject":"%d","teamId":null}]}}]}
                """.formatted(
                Instant.now().truncatedTo(ChronoUnit.MICROS), used, developer.getServerId(), developer.getNativeId()));

        assertThat(admits(consent, developer)).as("after the recovery").isFalse();
        assertThat(hasCase(named)).isFalse();
        assertThat(hasCase(unrelated)).isTrue();
    }

    /**
     * What the feedback plan and the sessions of an item hold about a person, and the cases that an administrator saved.
     * Each row goes with the person.
     */
    private static final List<String> GONE_WITH_THE_PERSON = List.of(
            "evaluation_case",
            "workflow_conversation",
            "feedback_plan",
            "feedback_plan_ended_session",
            "feedback_plan_problem",
            "item_news",
            "person_quiet",
            "send_intent",
            "send_pass",
            "session_item_read",
            "session_person");

    @Test
    void shouldEraseAgainTheFeedbackPlanTheCasesAndTheDecisionsOfAPerson() throws Exception {
        long account = signedInMember(persistUser("restore-planned-" + System.nanoTime()));
        long other = signedInMember(persistUser("restore-planned-colleague-" + System.nanoTime()));
        var author = identityOf(persistUser("restore-planned-author-" + System.nanoTime()));
        var theirs = new PersonErasureAllStoresFixture(jdbc, 970300L);
        theirs.seedFeedbackPlan(workspace.getId(), plannedItem(), account);
        theirs.seedWorkflowWork(account, workspace.getId(), author, mapper);
        var unrelated = new PersonErasureAllStoresFixture(jdbc, 970400L);
        long itemOfOther = plannedItem();
        unrelated.seedFeedbackPlan(workspace.getId(), itemOfOther, other);
        unrelated.seedWorkflowWork(other, workspace.getId(), author, mapper);
        UUID shared = problemOfTwo(itemOfOther, account, other);
        var before = theirs.snapshot();
        var othersBefore = unrelated.snapshot();
        var sharedBefore = problemOf(shared);
        var backup = AccountBackup.of(this, List.of(account));
        long mark = journalMark();
        long administrator = Objects.requireNonNull(persistOrganizationAdmin("Person data admin " + UUID.randomUUID())
                .getId());
        UUID request =
                service.preview(administrator, account, List.of()).request().getId();
        service.requestErasure(request, administrator, false, false);
        service.run(request);
        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertOnlyTheWorkIsLeft(theirs);
        String manifest = manifestAfter(mark);

        backup.restore(this, List.of(account));
        asARestore(restore -> restore.update("DELETE FROM person_data_request WHERE id = ?", request));
        assertThat(theirs.snapshot()).as("the rows are back").isEqualTo(before);
        for (String table : GONE_WITH_THE_PERSON)
            assertThat(theirs.left(table, mapper)).as(table).isNotEmpty();
        assertThat(toldAbout(shared)).containsExactlyInAnyOrder(account, other);

        recover(manifest);

        assertOnlyTheWorkIsLeft(theirs);
        assertThat(unrelated.snapshot()).as("the rows of the colleague").isEqualTo(othersBefore);
        assertThat(toldAbout(shared)).containsExactly(other);
        assertThat(problemOf(shared))
                .as("a problem that the colleague is told keeps its place and its names")
                .isEqualTo(sharedBefore);
    }

    /**
     * A comment that a session is still sending can arrive after the erasure deleted its send, and then nothing names
     * it. So the erasure of the person waits for the result of the send. A comment that arrived is a copy outside
     * Hephaestus: an administrator removes it and confirms that.
     */
    @Test
    void shouldWaitForACommentThatIsStillBeingSentAndListItWhenItArrived() {
        long account = signedInMember(persistUser("erase-sending-" + System.nanoTime()));
        long item = plannedItem();
        var theirs = new PersonErasureAllStoresFixture(jdbc, 970500L);
        theirs.seedFeedbackPlan(workspace.getId(), item, account);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update(
                "UPDATE send_intent SET state='ATTEMPTING' WHERE workspace_id=? AND item_id=? AND intent_key=?",
                workspace.getId(),
                item,
                Long.toString(account));
        long administrator = Objects.requireNonNull(persistOrganizationAdmin("Person data admin " + UUID.randomUUID())
                .getId());
        UUID request =
                service.preview(administrator, account, List.of()).request().getId();

        service.requestErasure(request, administrator, false, false);

        var waiting = service.get(request).request();
        assertThat(waiting.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(waiting.getFailureCode()).isEqualTo(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        assertThatThrownBy(() -> service.requestErasure(request, administrator, false, false))
                .as("a Resume while the comment is still being sent")
                .isInstanceOf(PersonDataCopyUnresolved.class);
        assertThat(theirs.left("send_intent", mapper))
                .as("the send stays while its comment can still arrive")
                .isNotEmpty();

        owner.update(
                "UPDATE send_intent SET state='CONFIRMED',receipt='note-41' WHERE workspace_id=? AND item_id=? AND intent_key=?",
                workspace.getId(),
                item,
                Long.toString(account));
        assertThatThrownBy(() -> service.requestErasure(request, administrator, false, false))
                .as("the comment arrived, and no confirmation covers it yet")
                .isInstanceOf(ExternalCopiesFoundOnResume.class);
        assertThat(service.get(request).externalDeliveries())
                .as("the request lists the comment for the administrator")
                .hasSize(1);

        service.requestErasure(request, administrator, true, false);
        service.run(request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(theirs.left("send_intent", mapper)).isEmpty();
    }

    private void assertOnlyTheWorkIsLeft(PersonErasureAllStoresFixture theirs) {
        for (String table : GONE_WITH_THE_PERSON)
            assertThat(theirs.left(table, mapper)).as(table).isEmpty();
        assertThat(theirs.left("workflow_decision", mapper))
                .as("the decision stays without the administrator")
                .singleElement()
                .satisfies(row -> assertThat(row.path("admin_id").isNull()).isTrue());
        assertThat(theirs.left("item_news_head", mapper))
                .as("the number of the item stays, and it names nobody")
                .singleElement()
                .satisfies(row -> assertThat(row.propertyNames())
                        .containsExactlyInAnyOrder("item_id", "workspace_id", "n", "revision"));
    }

    private UUID problemOfTwo(long item, long first, long second) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        UUID problem = UUID.randomUUID();
        owner.update("""
                INSERT INTO feedback_plan_problem(item_id,workspace_id,problem_id,state,version,revision,personal,serious,
                    places,names) VALUES (?,?,?,'OPEN',1,'A',false,false,ARRAY['7:9:src/Trips.java'],ARRAY['exportTrips'])
                """, item, workspace.getId(), problem);
        for (long person : List.of(first, second))
            owner.update("""
                    INSERT INTO feedback_plan(item_id,workspace_id,problem_id,person,account_id,place,state,owes,took_back,
                        unsure,elsewhere) VALUES (?,?,?,CAST(? AS text),?,'PRIVATE','PLANNED',false,false,false,false)
                    """, item, workspace.getId(), problem, Long.toString(person), person);
        return problem;
    }

    private String problemOf(UUID problem) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT to_jsonb(p)::text FROM feedback_plan_problem p WHERE problem_id=?",
                        String.class,
                        problem));
    }

    private List<@Nullable Long> toldAbout(UUID problem) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList("SELECT account_id FROM feedback_plan WHERE problem_id=?", Long.class, problem);
    }

    private long plannedItem() {
        long work = BoardRows.board(workspace.getId());
        items.submit(workspace.getId(), new ItemKind(ItemKind.CAPTURED_BOARD), work);
        return items.findSubmission(workspace.getId(), ItemKind.CAPTURED_BOARD, work)
                .orElseThrow()
                .itemId();
    }

    /**
     * The tables of one tool that only a complete sync fills. The restore test in {@code scripts/promises/restarts} has
     * no row in most of them.
     *
     * @param deleted an erasure deletes a person's rows here
     * @param kept these rows stay as the work of the team, and hold this after an erasure
     */
    private record SyncedStores(List<String> deleted, Map<String, String> kept) {}

    private static final String TEXT_ERASED = """
            {"author_id":null,"body":null,"authored_text_erased":true}""";

    private static final String MILESTONE_ERASED = """
            {"creator_id":null,"title":"Erased work","description":null,"authored_text_erased":true}""";

    private static final SyncedStores COMMITS = new SyncedStores(
            List.of("git.commit_file", "git.actor_account"), Map.of("git.commit", """
                    {"message":"","message_body":null,"text_erased":true}""", "git.actor", """
                    {"name":null,"email":null,"erased":true}"""));

    private static final SyncedStores GITHUB_STORES = new SyncedStores(
            List.of(
                    "github.organization_member",
                    "github.team_member",
                    "github.repository_collaborator",
                    "github.issue_assignee",
                    "github.pull_request_assignee",
                    "github.requested_reviewer"),
            Map.of(
                    "github.comment",
                    TEXT_ERASED,
                    "github.milestone",
                    MILESTONE_ERASED,
                    "github.requested_team",
                    """
                    {"requested_by_id":null}""",
                    "github.review",
                    TEXT_ERASED,
                    "github.review_comment",
                    TEXT_ERASED,
                    "github.review_thread",
                    """
                    {"resolved_by_id":null,"state":"RESOLVED"}"""));

    /** GitLab names a decision by its person, so the row goes and the merge request keeps what was decided. */
    private static final SyncedStores GITLAB_STORES = new SyncedStores(
            List.of(
                    "gitlab.group_member",
                    "gitlab.project_member",
                    "gitlab.issue_assignee",
                    "gitlab.merge_request_assignee",
                    "gitlab.reviewer",
                    "gitlab.approval"),
            Map.of(
                    "gitlab.discussion",
                    """
                    {"resolved_by_id":null,"resolved":true}""",
                    "gitlab.merge_request",
                    """
                    {"author_id":null,"merge_user_id":null,"approved":true,"changes_requested":true,
                     "authored_text_erased":true}""",
                    "gitlab.milestone",
                    MILESTONE_ERASED,
                    "gitlab.note",
                    TEXT_ERASED));

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldEraseAgainWhatOnlyACompleteSyncWritesAboutAPerson(IdentityProviderType tool) throws Exception {
        boolean gitHub = tool == IdentityProviderType.GITHUB;
        var stores = gitHub ? GITHUB_STORES : GITLAB_STORES;
        var developer = syncedUser(tool, "restore-synced-" + System.nanoTime());
        var colleague = syncedUser(tool, "restore-synced-colleague-" + System.nanoTime());
        long account = signedInMember(developer);
        long other = signedInMember(colleague);
        long provider = developer.getServerId();
        long developerId = Objects.requireNonNull(developer.getId());
        long colleagueId = Objects.requireNonNull(colleague.getId());
        // Commits of both tools are in one table, so each tool has its own IDs.
        long ids = gitHub ? 971000L : 973000L;
        var scope = gitHub ? workspace : gitLabWorkspace();
        var selected = OrganizationJobs.workspace(scope.getId());
        var theirs = new PersonErasureAllStoresFixture(jdbc, ids + 100);
        indexChange(
                scope,
                gitHub ? connection.getId() : WorkspaceTestFixtures.connectionOf(scope),
                gitHub,
                gitHub
                        ? theirs.seedGitHub(developerId, provider, ids)
                        : selected.call(() -> theirs.seedGitLab(
                                developerId, provider, ids, scope.getId(), WorkspaceTestFixtures.connectionOf(scope))));
        var unrelated = new PersonErasureAllStoresFixture(jdbc, ids + 1100);
        indexChange(
                scope,
                gitHub ? connection.getId() : WorkspaceTestFixtures.connectionOf(scope),
                gitHub,
                gitHub
                        ? unrelated.seedGitHub(colleagueId, provider, ids + 1000)
                        : selected.call(() -> unrelated.seedGitLab(
                                colleagueId,
                                provider,
                                ids + 1000,
                                scope.getId(),
                                WorkspaceTestFixtures.connectionOf(scope))));
        var sessions = new SessionStores(beans.getBean(RuntimeClient.class), mapper);
        long elsewhere = createWorkspace(
                        "restore-elsewhere-" + System.nanoTime(),
                        "Elsewhere",
                        "restore-elsewhere-" + System.nanoTime(),
                        AccountType.ORG,
                        colleague)
                .getId();
        sessions.saidNow(scope.getId(), other);
        sessions.saidNow(elsewhere, other);
        var before = selected.call(theirs::snapshot);
        var othersBefore = selected.call(unrelated::snapshot);
        var backup = AccountBackup.of(this, List.of(account));
        var synced = selected.call(theirs::held);
        var profile = fixtureRows.queryForMap("SELECT * FROM provider_user WHERE id = ?", developerId);
        var restrictions =
                fixtureRows
                        .queryForList("SELECT id FROM identity_restriction WHERE server_id = ?", UUID.class, provider)
                        .stream()
                        .map(Objects::requireNonNull)
                        .toList();
        long mark = journalMark();

        long administrator = Objects.requireNonNull(persistOrganizationAdmin("Person data admin " + UUID.randomUUID())
                .getId());
        UUID request =
                service.preview(administrator, account, List.of()).request().getId();
        service.requestErasure(request, administrator, false, false);
        service.run(request);
        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        selected.run(() -> assertErased(theirs, stores, account));
        assertOnlyTheWorkspaceOfTheirWorkForgot(sessions, scope.getId(), elsewhere, other);
        String manifest = manifestAfter(mark);
        assertThat(manifest).contains("PERSON_ERASED");

        backup.restore(this, List.of(account));
        asARestore(restore -> {
            restore.update("DELETE FROM person_data_request WHERE id = ?", request);
            restore.update(
                    "DELETE FROM identity_restriction WHERE server_id = ? AND id <> ALL(?)",
                    provider,
                    new SqlArrayValue("uuid", restrictions.toArray()));
            restore.update("DELETE FROM provider_user WHERE id = ?", developerId);
            Backup.insert(restore, "provider_user", profile, backup.workspace().generated());
            for (var row : synced) {
                restore.update(
                        "DELETE FROM " + row.table() + " WHERE " + PersonErasureAllStoresFixture.whereKeys(row.keys()),
                        row.keys().values().toArray());
                Backup.insert(
                        restore, row.table(), row.columns(), backup.workspace().generated());
            }
        });
        assertThat(selected.call(theirs::snapshot)).as("the rows are back").isEqualTo(before);
        for (var held : List.of(COMMITS, stores)) {
            for (String table : held.deleted())
                assertThat(selected.call(() -> theirs.left(table, mapper)))
                        .as(table)
                        .isNotEmpty();
        }

        sessions.saidNow(scope.getId(), other);

        recover(manifest);

        selected.run(() -> assertErased(theirs, stores, account));
        assertOnlyTheWorkspaceOfTheirWorkForgot(sessions, scope.getId(), elsewhere, other);
        assertThat(accounts.findById(account).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(selected.call(unrelated::snapshot))
                .as("the rows of the colleague")
                .isEqualTo(othersBefore);
        assertThat(accountId(colleague)).isEqualTo(other);

        // A restart before the replay record committed replays the same manifest, and finds nothing left to erase.
        var once = selected.call(theirs::snapshot);
        restoreJournal(mark);
        recover(manifest);
        assertThat(selected.call(theirs::snapshot)).as("after a second replay").isEqualTo(once);
        assertThat(selected.call(unrelated::snapshot))
                .as("the rows of the colleague after a second replay")
                .isEqualTo(othersBefore);
    }

    /** The session of the colleague could repeat the work of the person only in the workspace of that work. */
    private static void assertOnlyTheWorkspaceOfTheirWorkForgot(
            SessionStores sessions, long source, long elsewhere, long colleague) {
        assertThat(sessions.of(source, colleague)).containsExactly(SessionStores.UNRELATED);
        assertThat(sessions.of(elsewhere, colleague)).containsExactly(SessionStores.REPEATED, SessionStores.UNRELATED);
    }

    /** The account of a member who signed in, so it is not the one that the sync made. */
    private long signedInMember(ProviderUser user) {
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        long account = Objects.requireNonNull(persistAccount("Developer").getId());
        absorption.absorbUnclaimed(verifiedClaim(account, accountId(user), identityOf(user)));
        assertThat(accountId(user)).isEqualTo(account);
        return account;
    }

    private ProviderUser syncedUser(IdentityProviderType tool, String login) {
        if (tool == IdentityProviderType.GITHUB) return persistUser(login);
        return userRepository.saveAndFlush(TestUserFactory.createUser(System.nanoTime(), login, gitLabProvider()));
    }

    private void assertErased(PersonErasureAllStoresFixture person, SyncedStores stores, long account) {
        for (var held : List.of(COMMITS, stores)) {
            for (String table : held.deleted())
                assertThat(person.left(table, mapper)).as(table).isEmpty();
            held.kept()
                    .forEach((table, expected) -> assertThat(person.left(table, mapper))
                            .as(table)
                            // The person only co-authored one commit. Its message is the words of its author.
                            .filteredOn(row -> !row.path("message")
                                    .asString("")
                                    .equals(PersonErasureAllStoresFixture.OTHER_AUTHORS_MESSAGE))
                            .isNotEmpty()
                            .allSatisfy(row -> mapper.readTree(expected)
                                    .properties()
                                    .forEach(column -> assertThat(row.required(column.getKey()))
                                            .as(column.getKey())
                                            .isEqualTo(column.getValue()))));
        }
        person.assertNoPersonalContentOrReferences(account, mapper);
    }

    /** The admin blocks the account that the person uses, and its identity is newer there than the backup. */
    @ParameterizedTest(name = "the person has an account in the backup: {0}")
    @ValueSource(booleans = {true, false})
    void shouldRefuseTheSignInOfABlockedPersonWhoseIdentityWasLinkedAfterTheBackup(
            boolean known, @Autowired PeopleRegistryService people, @Autowired AccountService accountService)
            throws Exception {
        var provider = loginProvider("blocked-" + System.nanoTime());
        var identity = new PersonIdentity(namespace(provider), "109", null);
        List<Long> backedUp = new ArrayList<>();
        if (known) backedUp.add(people.ensureHuman(identity, "Synced member").requireAccountId());
        var backup = AccountBackup.of(this, backedUp);
        long used = Objects.requireNonNull(persistAccount("Developer").getId());
        long unclaimed = people.ensureHuman(identity, "Synced member").requireAccountId();
        long mark = journalMark();
        absorption.absorbUnclaimed(verifiedClaim(used, unclaimed, identity));
        accountService.adminSetStatus(used, Account.Status.BLOCKED, ownerAccount);
        assertThatThrownBy(() -> signIn(provider, "109"))
                .as("before the restore")
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        refused -> assertThat(refused.getError().getErrorCode())
                                .isEqualTo(AccountProvisioningService.ACCOUNT_BLOCKED));
        String manifest = manifestAfter(mark);

        backup.restore(this, List.of(unclaimed, used));
        recover(manifest);

        assertThatThrownBy(() -> signIn(provider, "109"))
                .as("after the recovery")
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        refused -> assertThat(refused.getError().getErrorCode())
                                .isEqualTo(AccountProvisioningService.ACCOUNT_BLOCKED));
        long restored = people.findHuman(identity).orElseThrow();
        assertThat(accountService
                        .adminSetStatus(restored, Account.Status.ACTIVE, ownerAccount)
                        .getStatus())
                .as("nobody signed in to it, so it waits for the person again")
                .isEqualTo(Account.Status.UNCLAIMED);
        if (known) {
            assertThat(signIn(provider, "109")).isEqualTo(restored);
            assertThat(accounts.findById(restored).orElseThrow().getDisplayName())
                    .isEqualTo("Synced member");
        } else {
            long another = Objects.requireNonNull(persistAccount("Developer").getId());
            absorption.absorbUnclaimed(verifiedClaim(another, restored, identity));
            assertThat(signIn(provider, "109")).isEqualTo(another);
        }
    }

    /** The copy holds neither the account nor its sessions and consents, so nothing but the choice needs the identity. */
    @Test
    void shouldNameAnAccountWithoutANameAtTheFirstSignInAfterARecovery(
            @Autowired PeopleRegistryService people,
            @Autowired AccountDirectory directory,
            @Autowired AccessTokenAdmission admission,
            @Autowired PrivacyJournal journal)
            throws Exception {
        var provider = loginProvider("nameless-" + System.nanoTime());
        var identity = new PersonIdentity(namespace(provider), "110", null);
        var backup = AccountBackup.of(this, List.of());
        long mark = journalMark();
        long account = signIn(provider, "110");
        UUID session = session(account);
        long consent = Objects.requireNonNull(fixtureRows.queryForObject("""
                INSERT INTO consent_decision
                    (account_id, purpose, granted, mechanism, notice_version, occurred_at, research_organization)
                VALUES (?, 'RESEARCH_PARTICIPATION', TRUE, 'ACCOUNT_SETTINGS', '2026-12-24', now(), 'Research group')
                RETURNING id
                """, Long.class, account));
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> journal.record(
                        PrivacyJournalKind.CONSENT_WITHDRAWN, Map.of("accountId", account, "consentId", consent)));
        directory.setAiChoice(account, AiChoice.NO_AI, "2026-12-24");
        String manifest = manifestAfter(mark);

        backup.restore(this, List.of(account));
        recover(manifest);
        long restored = people.findHuman(identity).orElseThrow();
        assertThat(accounts.findById(restored).orElseThrow().getDisplayName()).isEmpty();

        assertThat(admission.admit(session, Instant.now()))
                .as("a session that the copy does not hold")
                .isNotNull();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM consent_decision WHERE account_id = ?", Long.class, restored))
                .isZero();
        assertThat(signIn(provider, "110")).isEqualTo(restored);
        assertThat(accounts.findById(restored).orElseThrow().getDisplayName()).isEqualTo("user-110");
        assertThat(accountReads.find(restored).orElseThrow().aiChoice()).isEqualTo(AiChoice.NO_AI);
    }

    /** No account holds the identity, so the next sync adds the person again. An operator has to end it by hand. */
    @Test
    void shouldCountADepartureOfAPersonWhomTheRestoreDoesNotHold() throws Exception {
        var provider = loginProvider("left-" + System.nanoTime());
        assertThat(namespace(provider)).isPositive();

        var events = recovering("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"MEMBERSHIP_ENDED","recordedAt":"%s","refs":{"endedBy":"PERSON","workspaceId":%d,
                  "accountId":%d,"identities":%s}}]}
                """.formatted(
                        Instant.now().truncatedTo(ChronoUnit.MICROS),
                        workspace.getId(),
                        above(JournalIdSequence.ACCOUNT),
                        identitiesOf(provider, "114")));

        assertThat(completionValue(events, "person_data.recovery.identities.not_reached"))
                .isEqualTo(1);
    }

    /** The next sync still lists the person, and the person links the same identity again. */
    @Test
    void shouldKeepAPersonOutOfAWorkspaceThatTheyLeftAfterTheyLinkedAnIdentity(
            @Autowired ProviderSyncLocks locks, @Autowired ProviderMembers providerMembers) throws Exception {
        var developer = persistUser("restore-left-" + System.nanoTime());
        ensureMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);
        long unclaimed = accountId(developer);
        long used = Objects.requireNonNull(persistAccount("Developer").getId());
        var claim = verifiedClaim(used, unclaimed, identityOf(developer));
        var backup = AccountBackup.of(this, List.of(unclaimed, used));
        long mark = journalMark();
        absorption.absorbUnclaimed(claim);
        workspaceMembershipService.leave(workspace.getId(), used);
        String manifest = manifestAfter(mark);

        backup.restore(this, List.of(unclaimed, used));
        recover(manifest);
        ProviderSyncs.sync(
                new TransactionTemplate(transactions),
                locks,
                providerMembers,
                workspace,
                Map.of(Objects.requireNonNull(developer.getId()), ProviderMembers.Role.MEMBER));
        assertThat(membership(unclaimed).get("left_at"))
                .as("after the next member sync")
                .isNotNull();
        absorption.absorbUnclaimed(claim);

        assertThat(membership(used).get("left_at"))
                .as("after the person linked the identity again")
                .isNotNull();
    }

    /** The next sync lists the person as a member, so they come back as one, without the role that a person gave them. */
    @Test
    void shouldNotGiveBackTheAdminRoleThatARemovalEndedAfterThePersonLinkedAnIdentity(
            @Autowired ProviderSyncLocks locks, @Autowired ProviderMembers providerMembers) throws Exception {
        var developer = persistUser("restore-admin-" + System.nanoTime());
        ensureMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);
        long unclaimed = accountId(developer);
        long used = Objects.requireNonNull(persistAccount("Developer").getId());
        asOwner(() ->
                workspaceMembershipService.assignRole(workspace.getId(), unclaimed, Membership.WorkspaceRole.ADMIN));
        var backup = AccountBackup.of(this, List.of(unclaimed, used));
        long mark = journalMark();
        absorption.absorbUnclaimed(verifiedClaim(used, unclaimed, identityOf(developer)));
        asOwner(() -> workspaceMembershipService.removeMembership(workspace.getId(), used));
        String manifest = manifestAfter(mark);
        assertThat(manifest).contains("ADMIN");

        backup.restore(this, List.of(unclaimed, used));
        recover(manifest);
        ProviderSyncs.sync(
                new TransactionTemplate(transactions),
                locks,
                providerMembers,
                workspace,
                Map.of(Objects.requireNonNull(developer.getId()), ProviderMembers.Role.MEMBER));

        assertThat(fixtureRows.queryForObject(
                        "SELECT role FROM membership WHERE workspace_id = ? AND account_id = ?",
                        String.class,
                        workspace.getId(),
                        unclaimed))
                .isEqualTo("MEMBER");
    }

    private void asOwner(Runnable change) {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(ownerAccount))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        WorkspaceContextHolder.setContext(
                WorkspaceContext.fromWorkspace(workspace, Set.of(Membership.WorkspaceRole.OWNER), null));
        try {
            change.run();
        } finally {
            WorkspaceContextHolder.clearContext();
            SecurityContextHolder.clearContext();
        }
    }

    private static PersonIdentity identityOf(ProviderUser developer) {
        return new PersonIdentity(developer.getServerId(), Long.toString(developer.getNativeId()), null);
    }

    /** An older fact names only the identities of its day. Each link records the choice again, with its first time. */
    @Test
    void shouldKeepTheChoiceAndItsTimeForEveryIdentityThatWasLinkedAfterTheBackup(
            @Autowired PeopleRegistryService people, @Autowired AccountDirectory directory) throws Exception {
        var first = new PersonIdentity(namespace(loginProvider("linked-first-" + System.nanoTime())), "101", null);
        var second = new PersonIdentity(namespace(loginProvider("linked-second-" + System.nanoTime())), "102", null);
        long firstUnclaimed = people.ensureHuman(first, "Synced member").requireAccountId();
        long secondUnclaimed = people.ensureHuman(second, "Synced member").requireAccountId();
        long used = Objects.requireNonNull(persistAccount("Developer").getId());
        var backup = AccountBackup.of(this, List.of(firstUnclaimed, secondUnclaimed));
        long mark = journalMark();
        directory.setAiChoice(used, AiChoice.NO_AI, "2026-12-24");
        var decidedAt =
                Objects.requireNonNull(accountReads.find(used).orElseThrow().aiChoiceAt());
        absorption.absorbUnclaimed(verifiedClaim(used, firstUnclaimed, first));
        absorption.absorbUnclaimed(verifiedClaim(used, secondUnclaimed, second));
        String manifest = manifestAfter(mark);

        backup.restore(this, List.of(firstUnclaimed, secondUnclaimed, used));
        recover(manifest);
        // The same manifest is safe after a restart.
        recover(manifest);

        for (long account : List.of(firstUnclaimed, secondUnclaimed))
            assertThat(accountReads.find(account).orElseThrow())
                    .extracting(People.AccountView::aiChoice, People.AccountView::aiChoiceAt)
                    .containsExactly(AiChoice.NO_AI, decidedAt);
        assertThat(people.findHuman(first)).contains(firstUnclaimed);
        assertThat(people.findHuman(second)).contains(secondUnclaimed);
    }

    /** The two facts name different accounts of one person, whom only the identity connects. */
    @ParameterizedTest(name = "the later choice is in the backup: {0}")
    @ValueSource(booleans = {true, false})
    void shouldLetThePersonsLaterChoiceStandAgainstAnOlderNoAi(
            boolean inTheBackup, @Autowired PeopleRegistryService people) throws Exception {
        var provider = loginProvider("later-" + System.nanoTime());
        long unclaimed = people.ensureHuman(new PersonIdentity(namespace(provider), "103", null), "Synced member")
                .requireAccountId();
        long used = Objects.requireNonNull(persistAccount("Developer").getId());
        choose(unclaimed, AiChoice.CLOUD, "2026-03-01T00:00:00Z");
        if (inTheBackup) choose(used, AiChoice.CLOUD, "2026-06-01T00:00:00Z");
        String older = choiceFact(
                inTheBackup ? used : above(JournalIdSequence.ACCOUNT),
                "NO_AI",
                "2026-05-01T00:00:00Z",
                provider,
                "103");
        String later = choiceFact(used, "IN_HOUSE_ONLY", "2026-06-01T00:00:00Z", provider, "103");

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[%s]}
                """.formatted(inTheBackup ? older : older + "," + later));

        assertThat(accountReads.find(unclaimed).orElseThrow().aiChoice())
                .isEqualTo(inTheBackup ? AiChoice.CLOUD : AiChoice.IN_HOUSE_ONLY);
    }

    /** An identity moved from one used account to another, so two facts name it. Each fact still counts for its account. */
    @Test
    void shouldKeepNoAiOnTheAccountThatAFactNamesWhenItsIdentityMovedToAnotherAccount(
            @Autowired PeopleRegistryService people) throws Exception {
        var provider = loginProvider("moved-on-" + System.nanoTime());
        var identity = new PersonIdentity(namespace(provider), "115", null);
        long before = Objects.requireNonNull(persistAccount("Account before").getId());
        long after = Objects.requireNonNull(persistAccount("Account after").getId());

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[%s,%s]}
                """.formatted(
                        choiceFact(before, "NO_AI", "2026-05-01T00:00:00Z", provider, "115"),
                        choiceFact(after, "IN_HOUSE_ONLY", "2026-06-01T00:00:00Z", provider, "115")));

        assertThat(accountReads.find(before).orElseThrow().aiChoice()).isEqualTo(AiChoice.NO_AI);
        assertThat(accountReads.find(after).orElseThrow().aiChoice()).isEqualTo(AiChoice.IN_HOUSE_ONLY);
        assertThat(accountReads
                        .find(people.findHuman(identity).orElseThrow())
                        .orElseThrow()
                        .aiChoice())
                .as("the later of the two")
                .isEqualTo(AiChoice.IN_HOUSE_ONLY);
    }

    @Test
    void shouldLeaveAnIdentityThatAnotherPersonsAccountHoldsAndCountIt(@Autowired PeopleRegistryService people)
            throws Exception {
        var provider = loginProvider("moved-" + System.nanoTime());
        long other = signIn(provider, "104");
        var choice = accountReads.find(other).orElseThrow().aiChoice();
        long former = Objects.requireNonNull(persistAccount("Former holder").getId());
        String identities = identitiesOf(provider, "104");

        var events = recovering("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[%s,
                 {"kind":"ACCOUNT_SUSPENDED","recordedAt":"%s","refs":{"accountId":%d,"identities":%s}}]}
                """.formatted(
                        choiceFact(former, "NO_AI", "2026-05-01T00:00:00Z", provider, "104"),
                        Instant.now().truncatedTo(ChronoUnit.MICROS),
                        former,
                        identities));

        assertThat(completionValue(events, "person_data.recovery.identities.not_reached"))
                .isEqualTo(1);
        assertThat(accountReads.find(other).orElseThrow().aiChoice()).isEqualTo(choice);
        assertThat(signIn(provider, "104")).isEqualTo(other);
        assertThat(accountReads.find(former).orElseThrow().aiChoice()).isEqualTo(AiChoice.NO_AI);
        assertThat(fixtureRows.queryForObject("SELECT status FROM account WHERE id = ?", String.class, former))
                .isEqualTo("BLOCKED");
    }

    /** The person came back with another identity, and chose No AI again. */
    @Test
    void shouldMakeNoAccountForAnErasedIdentityAndKeepTheChoiceOfTheNewOne(@Autowired PeopleRegistryService people)
            throws Exception {
        var provider = loginProvider("came-back-" + System.nanoTime());
        // The restored database knows the provider, but neither identity.
        assertThat(namespace(provider)).isPositive();
        // No restored account links the erased identity, so an administrator authorizes its erasure.
        var administrator = persistAccount("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        accounts.saveAndFlush(administrator);
        long erased = above(JournalIdSequence.ACCOUNT);
        long back = erased + 1;
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,
                 "administratorAccountIds":{"ORG_ID":%d},"facts":[%s,
                 {"kind":"PERSON_ERASED","recordedAt":"%s","refs":{"accountId":%d,"externalCopiesRemoved":false,
                  "identities":%s}},%s]}
                """.formatted(
                        administrator.getId(),
                        choiceFact(erased, "NO_AI", "2026-05-01T00:00:00Z", provider, "105"),
                        Instant.now().truncatedTo(ChronoUnit.MICROS),
                        erased,
                        identitiesOf(provider, "105"),
                        choiceFact(back, "NO_AI", "2026-07-01T00:00:00Z", provider, "106"));

        recover(manifest);
        // The second run finds each fact applied.
        recover(manifest);

        assertThat(people.findHuman(new PersonIdentity(namespace(provider), "105", null)))
                .isEmpty();
        long again = people.findHuman(new PersonIdentity(namespace(provider), "106", null))
                .orElseThrow();
        assertThat(accountReads.find(again).orElseThrow().aiChoice()).isEqualTo(AiChoice.NO_AI);
    }

    /** The facts are older and name another account, so only the identity says that the person is erased. */
    @ParameterizedTest(name = "the erasure is {0}")
    @ValueSource(strings = {"in this run", "in the backup"})
    void shouldMakeNoAccountForAnErasedIdentityThatOlderFactsOfAnotherAccountName(
            String erasure, @Autowired PeopleRegistryService people) throws Exception {
        var provider = loginProvider("erased-elsewhere-" + System.nanoTime());
        var identity = new PersonIdentity(namespace(provider), "119", null);
        var administrator = persistAccount("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        accounts.saveAndFlush(administrator);
        long erased = above(JournalIdSequence.ACCOUNT);
        String identities = identitiesOf(provider, "119");
        String erasureFact = "";
        if (erasure.equals("in the backup")) databaseTestUtils.erase(identity.serverId(), "119", "");
        else erasureFact = """
                {"kind":"PERSON_ERASED","recordedAt":"%s","refs":{"accountId":%d,"externalCopiesRemoved":false,
                 "identities":%s}},""".formatted(Instant.now().truncatedTo(ChronoUnit.MICROS), erased, identities);

        var events = recovering("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,
                 "administratorAccountIds":{"ORG_ID":%1$d},"facts":[%2$s
                 {"kind":"ACCOUNT_SUSPENDED","recordedAt":"2026-05-01T00:00:00Z",
                  "refs":{"accountId":%3$d,"identities":%4$s}},
                 {"kind":"AI_CHOICE_NARROWED","recordedAt":"2026-05-01T00:00:00Z",
                  "refs":{"accountId":%3$d,"decidedAt":"2026-05-01T00:00:00Z","choice":"NO_AI","identities":%4$s}}]}
                """.formatted(administrator.getId(), erasureFact, erased + 1, identities));

        assertThat(people.findHuman(identity)).isEmpty();
        assertThat(completionValue(events, "person_data.recovery.identities.not_reached"))
                .isEqualTo(0);
    }

    /** Nobody signed in to the account, but it also holds an identity that the erasure does not name. */
    @Test
    void shouldStopWhenTheUnclaimedAccountOfAnErasedPersonHoldsAnotherIdentity(
            @Autowired PeopleRegistryService people) {
        var provider = loginProvider("shared-" + System.nanoTime());
        long unclaimed = people.ensureHuman(new PersonIdentity(namespace(provider), "107", null), "Synced member")
                .requireAccountId();
        var second = new Identity();
        second.setAccount(accounts.findById(unclaimed).orElseThrow());
        second.setServerId(namespace(loginProvider("shared-other-" + System.nanoTime())));
        second.setProviderUserKey("108");
        second.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(second);

        assertThatThrownBy(() -> recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","recordedAt":"%s","refs":{"accountId":%d,"externalCopiesRemoved":false,
                  "identities":%s}}]}
                """.formatted(
                                Instant.now().truncatedTo(ChronoUnit.MICROS),
                                above(JournalIdSequence.ACCOUNT),
                                identitiesOf(provider, "107"))))
                .hasStackTraceContaining("IDENTITY_INVALID");
        assertThat(fixtureRows.queryForObject("SELECT status FROM account WHERE id = ?", String.class, unclaimed))
                .isEqualTo("UNCLAIMED");
    }

    /**
     * A provider that was restored itself can give a user ID to somebody else. The account that the recovery made then
     * keeps the time of the lost link, which is older than the account of that person.
     */
    @ParameterizedTest(name = "a block: {0}, or No AI")
    @ValueSource(booleans = {true, false})
    void shouldRefuseALaterHolderOfTheUserIdAndKeepTheAccountForItsPerson(
            boolean block,
            @Autowired PeopleRegistryService people,
            @Autowired AccountDirectory directory,
            @Autowired AccountService accountService)
            throws Exception {
        var provider = loginProvider("reused-" + System.nanoTime());
        var identity = new PersonIdentity(namespace(provider), "111", null);
        var backup = AccountBackup.of(this, List.of());
        long mark = journalMark();
        long used = signIn(provider, "111");
        fixtureRows.update("UPDATE identity SET linked_at = '2026-02-01T00:00:00Z' WHERE account_id = ?", used);
        if (block) accountService.adminSetStatus(used, Account.Status.BLOCKED, ownerAccount);
        else directory.setAiChoice(used, AiChoice.NO_AI, "2026-12-24");
        String manifest = manifestAfter(mark);

        backup.restore(this, List.of(used));
        recover(manifest);

        long restored = people.findHuman(identity).orElseThrow();
        assertThatThrownBy(() -> signIn(provider, "111", "2026-03-01T00:00:00Z"))
                .as("the provider created this account after the lost link")
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        refused -> assertThat(refused.getError().getErrorCode())
                                .isEqualTo(AccountProvisioningService.IDENTITY_UNCERTAIN));
        if (block)
            assertThatThrownBy(() -> signIn(provider, "111"))
                    .as("the person themselves")
                    .isInstanceOfSatisfying(
                            OAuth2AuthenticationException.class,
                            refused -> assertThat(refused.getError().getErrorCode())
                                    .isEqualTo(AccountProvisioningService.ACCOUNT_BLOCKED));
        else assertThat(signIn(provider, "111")).as("the person themselves").isEqualTo(restored);
    }

    /** An operator can write a fact by hand and not know when the identity was linked. */
    @Test
    void shouldReachTheNewAccountWithEveryFactWhenOnlyOneSaysWhenTheIdentityWasLinked(
            @Autowired PeopleRegistryService people) throws Exception {
        var provider = loginProvider("half-dated-" + System.nanoTime());
        var identity = new PersonIdentity(namespace(provider), "116", null);

        var events = recovering("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_SUSPENDED","recordedAt":"2026-05-01T00:00:00Z",
                  "refs":{"accountId":%1$d,"identities":%2$s}},
                 {"kind":"AI_CHOICE_NARROWED","recordedAt":"2026-05-01T00:00:00Z",
                  "refs":{"accountId":%1$d,"decidedAt":"2026-05-01T00:00:00Z","choice":"NO_AI","identities":%3$s}}]}
                """.formatted(
                        above(JournalIdSequence.ACCOUNT),
                        identitiesOf(provider, "116"),
                        identitiesOf(provider, "116", "2026-02-01T00:00:00Z")));

        long made = people.findHuman(identity).orElseThrow();
        assertThat(accountReads.find(made).orElseThrow().aiChoice()).isEqualTo(AiChoice.NO_AI);
        assertThat(accounts.findById(made).orElseThrow().getStatus()).isEqualTo(Account.Status.BLOCKED);
        assertThat(completionValue(events, "person_data.recovery.identities.not_reached"))
                .isEqualTo(0);
    }

    /** Neither person is in the restore. The block replays first, and it is not about the later holder. */
    @Test
    void shouldMakeTheNewAccountForTheLastHolderThatTheFactsName(@Autowired PeopleRegistryService people)
            throws Exception {
        var provider = loginProvider("two-holders-" + System.nanoTime());
        var identity = new PersonIdentity(namespace(provider), "117", null);
        long former = above(JournalIdSequence.ACCOUNT);

        var events = recovering("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_SUSPENDED","recordedAt":"2026-02-15T00:00:00Z",
                  "refs":{"accountId":%d,"identities":%s}},
                 {"kind":"AI_CHOICE_NARROWED","recordedAt":"2026-05-01T00:00:00Z",
                  "refs":{"accountId":%d,"decidedAt":"2026-05-01T00:00:00Z","choice":"NO_AI","identities":%s}}]}
                """.formatted(
                        former,
                        identitiesOf(provider, "117", "2026-02-01T00:00:00Z"),
                        former + 1,
                        identitiesOf(provider, "117", "2026-03-01T00:00:00Z")));

        long holder = people.findHuman(identity).orElseThrow();
        assertThat(accountReads.find(holder).orElseThrow().aiChoice()).isEqualTo(AiChoice.NO_AI);
        assertThat(signIn(provider, "117", "2026-02-20T00:00:00Z")).isEqualTo(holder);
        assertThat(completionValue(events, "person_data.recovery.identities.not_reached"))
                .isEqualTo(1);
    }

    /** Two paths on one host are two instances. An older database also holds the address without a path. */
    @Test
    void shouldReachTheHolderOfTheSameUserIdOnEachInstanceOfOneHost(@Autowired PeopleRegistryService people)
            throws Exception {
        String host = "https://two-paths-" + System.nanoTime() + ".example";
        identityProviders.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, host));
        var one = identityProviders.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, host + "/a"));
        var other = identityProviders.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, host + "/b"));
        long account = above(JournalIdSequence.ACCOUNT);

        var events = recovering("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"AI_CHOICE_NARROWED","recordedAt":"2026-05-01T00:00:00Z",
                  "refs":{"accountId":%1$d,"decidedAt":"2026-05-01T00:00:00Z","choice":"NO_AI","identities":[
                   {"providerType":"GITLAB","serverId":%3$d,"subject":"118","linkedAt":"2026-02-01T00:00:00Z"}]}},
                 {"kind":"ACCOUNT_SUSPENDED","recordedAt":"2026-05-01T00:00:00Z",
                  "refs":{"accountId":%2$d,"identities":[
                   {"providerType":"GITLAB","serverId":%4$d,"subject":"118","linkedAt":"2026-03-01T00:00:00Z"}]}}]}
                """.formatted(account, account + 1, one.getId(), other.getId()));

        assertThat(completionValue(events, "person_data.recovery.identities.not_reached"))
                .isEqualTo(0);
        long chose = people.findHuman(new PersonIdentity(Objects.requireNonNull(one.getId()), "118", null))
                .orElseThrow();
        long blocked = people.findHuman(new PersonIdentity(Objects.requireNonNull(other.getId()), "118", null))
                .orElseThrow();
        assertThat(blocked).isNotEqualTo(chose);
        assertThat(accountReads.find(chose).orElseThrow().aiChoice()).isEqualTo(AiChoice.NO_AI);
        assertThat(accountReads.find(blocked).orElseThrow().aiChoice()).isNull();
        assertThat(fixtureRows.queryForList(
                        "SELECT status FROM account WHERE id IN (?, ?) ORDER BY id = ?",
                        String.class,
                        chose,
                        blocked,
                        blocked))
                .containsExactly("UNCLAIMED", "BLOCKED");
    }

    /** The restored database holds the later holder already, in an account that nobody signed in to. */
    @Test
    void shouldLeaveALaterHolderOfTheUserIdOutOfAChoiceAndABlock(@Autowired PeopleRegistryService people)
            throws Exception {
        var provider = loginProvider("reused-restored-" + System.nanoTime());
        long holder = linkedInMarch(people, provider, "112");
        long former = Objects.requireNonNull(persistAccount("Former holder").getId());
        String identities = identitiesOf(provider, "112", "2026-02-01T00:00:00Z");

        var events = recovering("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"AI_CHOICE_NARROWED","recordedAt":"2026-05-01T00:00:00Z",
                  "refs":{"accountId":%1$d,"decidedAt":"2026-05-01T00:00:00Z","choice":"NO_AI","identities":%2$s}},
                 {"kind":"ACCOUNT_SUSPENDED","recordedAt":"2026-05-01T00:00:00Z",
                  "refs":{"accountId":%1$d,"identities":%2$s}}]}
                """.formatted(former, identities));

        assertThat(completionValue(events, "person_data.recovery.identities.not_reached"))
                .isEqualTo(1);
        assertThat(accountReads.find(holder).orElseThrow().aiChoice()).isNull();
        assertThat(signIn(provider, "112", "2026-02-15T00:00:00Z")).isEqualTo(holder);
        assertThat(accountReads.find(former).orElseThrow().aiChoice()).isEqualTo(AiChoice.NO_AI);
    }

    @Test
    void shouldStopWhenALaterHolderOfTheUserIdHoldsTheIdentityOfAnErasedPerson(
            @Autowired PeopleRegistryService people) {
        var provider = loginProvider("reused-erased-" + System.nanoTime());
        long holder = linkedInMarch(people, provider, "113");

        assertThatThrownBy(() -> recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","recordedAt":"%s","refs":{"accountId":%d,"externalCopiesRemoved":false,
                  "identities":%s}}]}
                """.formatted(
                                Instant.now().truncatedTo(ChronoUnit.MICROS),
                                above(JournalIdSequence.ACCOUNT),
                                identitiesOf(provider, "113", "2026-02-01T00:00:00Z"))))
                .hasStackTraceContaining("IDENTITY_INVALID");
        assertThat(fixtureRows.queryForObject("SELECT status FROM account WHERE id = ?", String.class, holder))
                .isEqualTo("UNCLAIMED");
    }

    private long linkedInMarch(PeopleRegistryService people, LoginProvider provider, String subject) {
        long account = people.ensureHuman(new PersonIdentity(namespace(provider), subject, null), "Synced member")
                .requireAccountId();
        fixtureRows.update("UPDATE identity SET linked_at = '2026-03-01T00:00:00Z' WHERE account_id = ?", account);
        return account;
    }

    private void choose(long account, AiChoice choice, String decidedAt) {
        fixtureRows.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = ?::timestamptz WHERE id = ?",
                choice.name(),
                decidedAt,
                account);
    }

    private String identitiesOf(LoginProvider provider, String subject) {
        return """
                [{"providerType":"GITLAB","serverId":%d,"subject":"%s"}]""".formatted(namespace(provider), subject);
    }

    private String identitiesOf(LoginProvider provider, String subject, String linkedAt) {
        return """
                [{"providerType":"GITLAB","serverId":%d,"subject":"%s","linkedAt":"%s"}]""".formatted(namespace(provider), subject, linkedAt);
    }

    private String choiceFact(long account, String choice, String decidedAt, LoginProvider provider, String subject) {
        return """
                {"kind":"AI_CHOICE_NARROWED","recordedAt":"%2$s",
                 "refs":{"accountId":%1$d,"decidedAt":"%2$s","choice":"%3$s","identities":%4$s}}
                """.formatted(account, decidedAt, choice, identitiesOf(provider, subject));
    }

    private boolean admits(ScmCaptureConsent consent, ProviderUser developer) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactions)
                .execute(status -> consent.mayRead(
                        consent.contributorsFor(List.of(developer)).apply(developer))));
    }

    /**
     * The workspace and the accounts as a backup holds them. An account that is not in it is newer than the backup. No
     * account has a session or a consent in it.
     */
    private record AccountBackup(
            Backup workspace,
            List<Map<String, @Nullable Object>> accounts,
            List<Map<String, @Nullable Object>> identities) {

        static AccountBackup of(ErasureRecoveryRestoreIntegrationTest test, List<Long> accountIds) {
            return new AccountBackup(
                    Backup.of(test.jdbc, test.workspace.getId()),
                    rowsOf(test.jdbc, "account", "id", accountIds),
                    rowsOf(test.jdbc, "identity", "account_id", accountIds));
        }

        private static List<Map<String, @Nullable Object>> rowsOf(
                JdbcTemplate jdbc, String table, String key, List<Long> accountIds) {
            return jdbc.queryForList(
                    "SELECT * FROM " + table + " WHERE " + key + " = ANY(?)",
                    new SqlArrayValue("bigint", accountIds.toArray()));
        }

        /** Restores the workspace, and of these accounts the ones that the backup holds. */
        void restore(ErasureRecoveryRestoreIntegrationTest test, List<Long> accountIds) throws SQLException {
            workspace.restore();
            var administrator = PostgreSQLTestContainer.administrator();
            try (var session = DriverManager.getConnection(
                    administrator.jdbcUrl(), administrator.username(), administrator.password())) {
                session.setAutoCommit(false);
                var restore = new JdbcTemplate(new SingleConnectionDataSource(session, true));
                restore.execute("SET LOCAL session_replication_role = replica");
                restore.execute("SET LOCAL search_path TO "
                        + test.jdbc.queryForObject("SELECT current_schema()", String.class));
                for (long id : accountIds) {
                    for (var table : List.of("issued_jwt", "consent_decision", "identity"))
                        restore.update("DELETE FROM " + table + " WHERE account_id = ?", id);
                    restore.update("DELETE FROM account WHERE id = ?", id);
                }
                for (var row : accounts) Backup.insert(restore, "account", row, Set.of());
                for (var row : identities) Backup.insert(restore, "identity", row, Set.of());
                session.commit();
            }
        }
    }

    /** The manifest with every fact that the journal recorded after the mark, as the operator copies them. */
    private String manifestAfter(long mark) {
        return """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[%s]}
                """.formatted(jdbc.queryForObject("""
                SELECT string_agg(jsonb_build_object(
                    'entryId', entry_id, 'kind', kind, 'recordedAt', recorded_at, 'refs', refs)::text, ',')
                FROM privacy_journal WHERE id > ?
                """, String.class, mark));
    }

    @Test
    void shouldRestoreAnOptOutEvenWhenTheBackupHasNoSubscription(@Autowired PrivacyJournal journal) throws Exception {
        long mark = journalMark();
        var tx = new TransactionTemplate(transactions);
        tx.executeWithoutResult(status -> journal.record(
                PrivacyJournalKind.CONNECTION_ALERTS_CHANGED,
                Map.of("accountId", ownerAccount, "enabled", false, "decidedAt", Instant.now())));
        String manifest = manifestAfter(mark);
        recover(manifest);
        recover(manifest);
        tx.executeWithoutResult(status -> {
            beans.getBean(OwnerScope.class).ofJob(ownerAccount);
            assertThat(fixtureRows.queryForList(
                            "SELECT enabled FROM notification_subscription WHERE account_id = ? AND kind = 'WORKSPACE_ALERTS'",
                            Boolean.class,
                            ownerAccount))
                    .containsExactly(false);
        });
    }

    @Test
    void shouldRevokeRestoredSlackGrantsEvenWithoutLaterFacts() throws Exception {
        var slack = ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T-restore", null, null));
        long connectionId = Objects.requireNonNull(connections.save(slack).getId());
        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                workspace.getId(),
                rows -> assertThat(rows.update("""
                INSERT INTO slack.direct_message_grant
                    (workspace_id,account_id,connection_id,slack_user_id,granted_at)
                VALUES (?,?,?,'UTARGET',now())
                """, workspace.getId(), ownerAccount, connectionId))
                        .isOne());

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":true,"facts":[]}
                """);

        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                workspace.getId(),
                rows -> assertThat(rows.queryForObject(
                                "SELECT count(*) FROM slack.direct_message_grant WHERE workspace_id=? AND account_id=?",
                                Long.class,
                                workspace.getId(),
                                ownerAccount))
                        .isZero());
    }

    /** No fact names a withdrawn confirmation, so a recovery asks each person again. */
    @Test
    void shouldAskAgainWhetherTheAiChoiceCoversPersonalConversations(@Autowired AccountDirectory directory)
            throws Exception {
        long confirmed = member();
        restoreAiChoice(confirmed, AiChoice.CLOUD, Instant.now().minus(Duration.ofDays(1)));
        fixtureRows.update("UPDATE account SET ai_personal_scope_at = ai_choice_at WHERE id = ?", confirmed);

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":true,"facts":[]}
                """);

        assertThat(fixtureRows.queryForMap(
                        "SELECT ai_choice, ai_personal_scope_at FROM account WHERE id = ?", confirmed))
                .containsEntry("ai_choice", "CLOUD")
                .containsEntry("ai_personal_scope_at", null);
    }

    /** The columns of the account as a backup holds them. */
    private void restoreAiChoice(long account, AiChoice choice, Instant at) {
        fixtureRows.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = ?, ai_choice_wording = '2026-12-22' WHERE id = ?",
                choice.name(),
                Timestamp.from(at),
                account);
    }

    /** The facts that the journal recorded after the mark, in the shape that the operator copies into the manifest. */
    private String aiChoiceFacts(long mark) {
        return Objects.requireNonNull(fixtureRows.queryForObject("""
                SELECT string_agg(jsonb_build_object(
                    'entryId', entry_id, 'kind', kind, 'recordedAt', recorded_at, 'refs', refs)::text, ',')
                FROM privacy_journal WHERE id > ? AND kind = 'AI_CHOICE_NARROWED'
                """, String.class, mark));
    }

    /** After a restore, new accounts never reuse an ID that the privacy journal names. */
    @Test
    void shouldGiveANewAccountAnIdAboveEveryAccountThatTheManifestNames() throws Exception {
        long named = above(JournalIdSequence.ACCOUNT);

        recover(membershipEnded(named, "\"endedBy\":\"PROVIDER\","));
        // A later manifest that names a lower account does not move the sequence back.
        recover(membershipEnded(named - 5 * RecoveryJournal.ID_MARGIN, "\"endedBy\":\"PROVIDER\","));

        assertThat(member()).isGreaterThan(named);
    }

    /** A research release names the accounts of its subjects, and a new account takes none of their IDs. */
    @Test
    void shouldGiveANewAccountAnIdAboveEveryAccountThatAReleaseNames() throws Exception {
        long named = above(JournalIdSequence.ACCOUNT);

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"RESEARCH_DATASET_RELEASED","refs":{"datasetId":"%s","workspaceId":%d,
                  "receiptDigest":"%s","releasedAt":"2026-01-02T00:00:00Z","useUntil":"2026-03-02T00:00:00Z",
                  "subjectLinks":[{"accountId":%d,"rowKey":"row-1","grantId":1}]}}]}
                """.formatted(UUID.randomUUID(), workspace.getId(), "a".repeat(64), named));

        assertThat(member()).isGreaterThan(named);
    }

    /** Each sequence that a fact can name moves past the highest ID that the journal recorded with the fact. */
    @Test
    void shouldGiveEachNewRowAnIdAboveTheMarkThatTheJournalRecorded() throws Exception {
        Map<String, Long> marks = new TreeMap<>();
        for (var sequence : JournalIdSequence.values()) marks.put(sequence.mark(), above(sequence));

        long subject = member();
        recover(markedFact(subject, marks));
        assertThat(fixtureRows.queryForObject(
                        """
                SELECT count(*) FROM privacy_journal
                WHERE kind='MEMBERSHIP_ENDED' AND refs->>'accountId'=? AND id_marks=CAST(? AS jsonb)
                """, Long.class, Long.toString(subject), mapper.writeValueAsString(marks)))
                .isOne();

        for (var sequence : JournalIdSequence.values()) {
            assertThat(nextId(sequence))
                    .as(sequence.mark())
                    .isGreaterThan(Objects.requireNonNull(marks.get(sequence.mark())));
        }
        assertThat(member()).isGreaterThan(Objects.requireNonNull(marks.get("account")));

        // A later manifest with lower marks moves no sequence back.
        Map<String, Long> moved = new TreeMap<>();
        for (var sequence : JournalIdSequence.values()) moved.put(sequence.mark(), lastValue(sequence));
        Map<String, Long> lower = new TreeMap<>();
        for (var sequence : JournalIdSequence.values()) lower.put(sequence.mark(), 1L);
        recover(markedFact(member(), lower));
        for (var sequence : JournalIdSequence.values()) {
            assertThat(lastValue(sequence))
                    .as(sequence.mark())
                    .isGreaterThanOrEqualTo(Objects.requireNonNull(moved.get(sequence.mark())));
        }
    }

    /**
     * Accounts that were created after the backup, with no fact after them: the restore lost them, and no fact names
     * them. A new account takes none of the IDs that the margin keeps free above the restored sequence.
     */
    @Test
    void shouldGiveANewAccountNoIdThatAnAccountAfterTheBackupCanHold() throws Exception {
        long restored = highest(JournalIdSequence.ACCOUNT);

        recover("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":true,"facts":[]}
                """);

        assertThat(member()).isGreaterThan(restored + RecoveryJournal.ID_MARGIN);
    }

    /**
     * A restored row can have a higher ID than its sequence gave out. The rows of both tools share one sequence, so the
     * highest of them counts, whichever tool has it. Slack messages have a sequence of their own.
     */
    @Test
    void shouldGiveEachNewRowAnIdAboveEveryStoredRowOfItsSequence() throws Exception {
        String noFacts = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":true,"facts":[]}
                """;
        var gitLabWorkspace = gitLabWorkspace();
        connectProject(gitLabWorkspace, gitLabProject(gitLabWorkspace.getAccountLogin() + "/stored-project"));
        for (boolean gitLabIsHighest : new boolean[] {false, true}) {
            long lower = above(JournalIdSequence.TOOL_ROW);
            long highest = lower + 5 * RecoveryJournal.ID_MARGIN;
            store("github.connected_repository", workspace, gitLabIsHighest ? lower : highest);
            store("gitlab.connected_project", gitLabWorkspace, gitLabIsHighest ? highest : lower);

            recover(noFacts);

            assertThat(nextId(JournalIdSequence.TOOL_ROW))
                    .as(gitLabIsHighest ? "GitLab has the highest ID" : "GitHub has the highest ID")
                    .isGreaterThan(highest);
        }

        slackMessage("1.000001", "The only message");
        long message = above(JournalIdSequence.SLACK_MESSAGE);
        store("slack.message", workspace, message);

        recover(noFacts);

        assertThat(nextId(JournalIdSequence.SLACK_MESSAGE)).isGreaterThan(message);
    }

    /** Gives the only row of the workspace in this table an ID that its sequence did not reach. */
    private void store(String table, Workspace owner, long id) {
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .update("UPDATE " + table + " SET id = ? WHERE workspace_id = ?", id, owner.getId()))
                .as(table)
                .isOne();
    }

    /** A manifest whose fact names a sequence that this release does not know stops before the first fact. */
    @Test
    void shouldReplayNothingWhenAFactMarksAnUnknownSequence() throws Exception {
        long member = member();

        assertThatThrownBy(() -> recover(markedFact(member, Map.of("unknown_table", 1L))))
                .hasStackTraceContaining("MANIFEST_INVALID");

        assertThat(membership(member)).extractingByKey("left_at").isNull();
    }

    /** Row 31, the removal that the research steward owed and recorded after the recovery point. */
    @Test
    void shouldOweAndRecordTheRemovalOfAReleasedRowAgain() throws Exception {
        UUID dataset = disclosure();
        subject(dataset, ROW_OWED, ownerAccount);
        subject(dataset, ROW_RECORDED, member());
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"RESEARCH_REMOVAL_OWED","recordedAt":"2026-02-01T00:00:00Z",
                  "refs":{"datasetId":"%1$s","rowKey":"%2$s","reason":"CONSENT_WITHDRAWN"}},
                 {"kind":"RESEARCH_REMOVAL_OWED","recordedAt":"2026-02-01T00:00:00Z",
                  "refs":{"datasetId":"%1$s","rowKey":"%3$s","reason":"ACCOUNT_ERASED"}},
                 {"kind":"RESEARCH_REMOVAL_RECORDED",
                  "refs":{"datasetId":"%1$s","rowKeys":["%3$s"],"removedAt":"2026-02-02T00:00:00Z"}}]}
                """.formatted(dataset, ROW_OWED, ROW_RECORDED);

        recover(manifest);

        assertThat(subjectState(dataset, ROW_OWED))
                .containsEntry("removal_reason", "CONSENT_WITHDRAWN")
                .containsEntry("removed_at", null);
        assertThat(subjectState(dataset, ROW_RECORDED))
                .containsEntry("removal_reason", "ACCOUNT_ERASED")
                .containsEntry("account_id", null)
                .extractingByKey("removed_at")
                .isNotNull();
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(subjectState(dataset, ROW_OWED)).containsEntry("removal_reason", "CONSENT_WITHDRAWN");
    }

    /** Row 31, the closure of a disclosure whose subject mapping was erased after the recovery point. */
    @Test
    void shouldEraseAgainTheSubjectMappingOfAClosedDisclosure() throws Exception {
        UUID dataset = disclosure();
        subject(dataset, ROW_OWED, ownerAccount);
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"RESEARCH_MAPPING_ERASED",
                  "refs":{"datasetId":"%s","closure":"DESTROYED","closedAt":"2026-02-03T00:00:00Z"}}]}
                """.formatted(dataset);

        recover(manifest);

        assertThat(fixtureRows.queryForMap("SELECT closure FROM research_disclosure WHERE id = ?", dataset))
                .containsEntry("closure", "DESTROYED");
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM research_disclosure_subject WHERE disclosure_id = ?",
                        Integer.class,
                        dataset))
                .as("the restore's identifying links are gone")
                .isZero();
        // The same manifest is safe after a restart.
        recover(manifest);
        assertThat(fixtureRows.queryForMap("SELECT closure FROM research_disclosure WHERE id = ?", dataset))
                .containsEntry("closure", "DESTROYED");
    }

    @Test
    void shouldKeepOnlyTheMissingReleaseDaysAcrossRepeatedRecovery() throws Exception {
        UUID missing = UUID.randomUUID();
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"RESEARCH_DATASET_RELEASED","refs":{"datasetId":"%s","workspaceId":%d,
                  "receiptDigest":"%s","releasedAt":"2026-01-09T00:00:00Z","useUntil":"%s",
                  "windowFrom":"2026-01-02T00:00:00Z","windowTo":"2026-01-04T00:00:00Z",
                  "subjectLinks":[{"accountId":1,"rowKey":"row-1","grantId":1}]}},
                 {"kind":"RESEARCH_DATASET_RELEASED","refs":{"datasetId":"%s","workspaceId":%d,
                  "receiptDigest":"%s","releasedAt":"2026-01-10T00:00:00Z","useUntil":"2026-03-02T00:00:00Z",
                  "windowFrom":"2026-01-06T00:00:00Z","windowTo":"2026-01-08T00:00:00Z",
                  "subjectLinks":[{"accountId":2,"rowKey":"row-2","grantId":2}]}}]}
                """.formatted(
                        missing,
                        workspace.getId(),
                        "a".repeat(64),
                        Instant.now().plus(30, ChronoUnit.DAYS),
                        UUID.randomUUID(),
                        workspace.getId(),
                        "b".repeat(64));

        long journal = journalMark();
        recover(manifest);
        // A restart after the reservation committed but before the journal recorded the replay.
        restoreJournal(journal);
        recover(manifest);

        assertThat(fixtureRows.queryForObject(
                        "SELECT recovered_research_periods FROM workspace WHERE id = ?",
                        String.class,
                        workspace.getId()))
                .isEqualTo("{[2026-01-02,2026-01-04),[2026-01-06,2026-01-08)}");
        assertThat(fixtureRows.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM research_disclosure WHERE id = ?)", Boolean.class, missing))
                .isFalse();
    }

    /** Row 32: a release whose disclosure the restore lacks is counted and named, and recovery goes on. */
    @Test
    void shouldCompleteWithUnknownReleasesWhenTheRestoreLacksTheDisclosureOfARelease() throws Exception {
        UUID unknown = UUID.randomUUID();
        UUID known = disclosure();
        double before = unknownReleases();
        String manifest = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"RESEARCH_DATASET_RELEASED","refs":{"datasetId":"%1$s","workspaceId":%3$d,
                  "receiptDigest":"%4$s","releasedAt":"2026-01-02T00:00:00Z","useUntil":"2026-03-02T00:00:00Z",
                  "subjectLinks":[{"accountId":1,"rowKey":"row-1","grantId":1}]}},
                 {"kind":"RESEARCH_DATASET_RELEASED","refs":{"datasetId":"%2$s","workspaceId":%3$d,
                  "receiptDigest":"%4$s","releasedAt":"2026-01-02T00:00:00Z","useUntil":"2026-03-02T00:00:00Z",
                  "subjectLinks":[{"accountId":1,"rowKey":"row-1","grantId":1}]}}]}
                """.formatted(unknown, known, workspace.getId(), "a".repeat(64));

        var events = recovering(manifest);

        assertThat(completionValue(events, "person_data.recovery.status")).isEqualTo("COMPLETED_WITH_UNKNOWN_RELEASES");
        assertThat(completionValue(events, "person_data.recovery.releases.without_disclosure"))
                .isEqualTo(1);
        assertThat(fixtureRows.queryForObject(
                        "SELECT recovered_research_periods FROM workspace WHERE id = ?",
                        String.class,
                        workspace.getId()))
                .isEqualTo("{(,2026-01-04)}");
        assertThat(fixtureRows.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM research_disclosure WHERE id = ?)", Boolean.class, unknown))
                .isFalse();
        assertThat(unknownReleases() - before).isEqualTo(1.0);
        assertThat(events.stream().map(ILoggingEvent::getKeyValuePairs).flatMap(List::stream))
                .anyMatch(pair -> pair.key.equals("research.dataset.id") && unknown.equals(pair.value))
                .noneMatch(pair -> pair.key.equals("research.dataset.id") && known.equals(pair.value));
    }

    @Test
    void shouldLeaveTheSameRowsWhenTheSameManifestIsAppliedTwice() throws Exception {
        // The rows that a restore brought back, of every kind but a workspace purge, which would erase the rest.
        long edited = slackMessage("1700000001.000100", "Words before the edit");
        long deleted = slackMessage("1700000002.000200", "Words before the delete");
        fixtureRows.update(
                "INSERT INTO slack.channel (workspace_id, server_id, connection_id, slack_team_id, slack_channel_id, consent_state, created_at)"
                        + " VALUES (?, ?, ?, 'T-restore', 'C-erased', 'ACTIVE', '2025-12-31T00:00:00Z')",
                workspace.getId(),
                WorkFixtures.slackServer(workspace.getId()),
                WorkFixtures.active(workspace.getId(), ThreadEvents.THREAD));
        long inChannel = slackMessage("1700000003.000300", "Words in a channel that is later erased");
        fixtureRows.update("UPDATE slack.message SET slack_channel_id = 'C-erased' WHERE id = ?", inChannel);
        new SlackThreadTestSupport(jdbc)
                .seedThread(workspace.getId(), "C-erased", "1700000003.000300", "1700000003.000300", 1, "{}");
        long outlineId = outlineConnection();
        String collectionId = UUID.randomUUID().toString();
        mirror(outlineId, collectionId, "decision-record");
        // A fact whose erasure finds nothing: the channel was never stored.
        String manifest =
                """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"CONNECTION_ERASED","refs":{"workspaceId":%1$d,"connectionId":%2$d}},
                 {"kind":"COLLECTION_ERASED","refs":{"workspaceId":%1$d,"connectionId":%3$d,"collectionId":"%4$s"}},
                 {"kind":"SLACK_MESSAGE_CHANGED","refs":{"workspaceId":%1$d,"messageId":%5$d,"change":"EDITED"}},
                 {"kind":"SLACK_MESSAGE_CHANGED","refs":{"workspaceId":%1$d,"messageId":%6$d,"change":"DELETED"}},
                 {"kind":"SLACK_CHANNEL_ERASED","refs":{"workspaceId":%1$d,"channelId":"C-erased"}},
                 {"kind":"SLACK_CHANNEL_ERASED","refs":{"workspaceId":%1$d,"channelId":"C-never-stored"}}]}
                """.formatted(workspace.getId(), connection.getId(), outlineId, collectionId, edited, deleted);

        long journal = journalMark();
        recover(manifest);
        var once = erasedRows();
        assertThat(state()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(slackText(edited)).isNull();
        assertThat(slackRows("C-erased")).isZero();
        assertThat(mirrored(collectionId)).isZero();

        // A restart before the replay record committed replays the same manifest: each step finds its target erased
        // and changes nothing.
        restoreJournal(journal);
        recover(manifest);
        assertThat(erasedRows()).isEqualTo(once);
    }

    /** The rows of the workspace that the manifest's erasures touch, each as JSON text. */
    private List<@Nullable String> erasedRows() {
        var rows = new ArrayList<@Nullable String>();
        for (String table : List.of(
                "connection",
                "outline.collection",
                "outline.document",
                "slack.message",
                "slack.thread",
                "slack.channel")) {
            String query = "SELECT to_jsonb(t)::text FROM " + table + " t WHERE t.workspace_id = ? ORDER BY 1";
            rows.addAll(OrganizationJobs.workspace(workspace.getId())
                    .call(() -> fixtureRows.queryForList(query, String.class, workspace.getId())));
        }
        return rows;
    }

    private long outlineConnection() {
        var outline = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://outline.example.test", "team-" + workspace.getId()));
        outline.setCredentials(new BearerToken("outline-token", null), credentials);
        ConnectionFixtures.reachState(outline, ConnectionState.ACTIVE);
        return Objects.requireNonNull(connections.save(outline).getId());
    }

    /** A registered collection of the Outline connection with one mirrored document. */
    private void mirror(long outlineId, String collectionId, String documentId) {
        OrganizationJobs.workspace(workspace.getId()).run(() -> store(outlineId, collectionId, documentId));
    }

    private void store(long outlineId, String collectionId, String documentId) {
        var collection = new OutlineCollection();
        collection.setWorkspaceId(workspace.getId());
        collection.setConnectionId(outlineId);
        collection.setCollectionId(collectionId);
        collection.setName(documentId);
        collection.setState(OutlineCollection.MirrorState.ENABLED);
        collection.setSyncStatus(OutlineCollection.SyncStatus.COMPLETE);
        outlineCollections.save(collection);
        var document = new OutlineDocument();
        document.setWorkspaceId(workspace.getId());
        document.setConnectionId(outlineId);
        document.setCollectionId(collectionId);
        document.setDocumentId(documentId);
        document.setItemId(
                WorkFixtures.supply(workspace.getId(), outlineId, new ItemKind(ItemKind.DOCUMENT), documentId, null)
                        .itemId());
        document.setTitle(documentId);
        document.setBodyMarkdown("# Words of " + documentId);
        outlineDocuments.save(document);
    }

    private int mirrored(String collectionId) {
        Integer count = OrganizationJobs.workspace(workspace.getId())
                .call(() -> fixtureRows.queryForObject(
                        "SELECT count(*) FROM outline.document WHERE workspace_id = ? AND collection_id = ?",
                        Integer.class,
                        workspace.getId(),
                        collectionId));
        return count == null ? 0 : count;
    }

    /** A ready export with the given words, published under its owner's export fence as the export worker does. */
    private static long readyExport(long accountId, String words) {
        JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
        return Objects.requireNonNull(new TransactionTemplate(
                        new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())))
                .execute(status -> {
                    owner.queryForList(ReadyExportFence.LOCK, accountId);
                    return owner.queryForObject("""
                                    INSERT INTO account_export(account_id, status, completed_at, expires_at, payload)
                                    VALUES (?, 'READY', now(), now() + interval '1 day', ?) RETURNING id
                                    """, Long.class, accountId, words.getBytes(StandardCharsets.UTF_8));
                }));
    }

    private static String exportStatus(long exportId) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject("SELECT status FROM account_export WHERE id = ?", String.class, exportId));
    }

    private void restoreExports(List<Map<String, @Nullable Object>> exports) throws SQLException {
        asARestore(restore -> {
            for (var export : exports) {
                restore.update(
                        "UPDATE account_export SET status = ?, payload = ? WHERE id = ?",
                        export.get("status"),
                        export.get("payload"),
                        export.get("id"));
            }
        });
    }

    /**
     * Writes in one transaction without foreign keys, and with no trigger but those that always run. The triggers that
     * keep an erased person out always run, so remove the restrictions of the person first.
     */
    private void asARestore(Consumer<JdbcTemplate> writes) throws SQLException {
        var administrator = PostgreSQLTestContainer.administrator();
        try (var session = DriverManager.getConnection(
                administrator.jdbcUrl(), administrator.username(), administrator.password())) {
            session.setAutoCommit(false);
            var restore = new JdbcTemplate(new SingleConnectionDataSource(session, true));
            restore.execute("SET LOCAL session_replication_role = replica");
            restore.execute(
                    "SET LOCAL search_path TO " + fixtureRows.queryForObject("SELECT current_schema()", String.class));
            writes.accept(restore);
            session.commit();
        }
    }

    private long journalMark() {
        return Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT coalesce(max(id), 0) FROM privacy_journal", Long.class));
    }

    /** The journal as it was at the mark: a restore, or a restart before the replay record committed. */
    private void restoreJournal(long mark) {
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM privacy_journal WHERE id > ?", mark);
    }

    private static final String GITLAB_URL = "https://gitlab.example.test";
    private static final String ROW_OWED = "p_aaaaaaaaaaaaaaaaaaaaaaaaab";
    private static final String ROW_RECORDED = "p_aaaaaaaaaaaaaaaaaaaaaaaaac";

    private long slackMessageBy(String ts, String author, String text) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO slack.message (workspace_id, slack_team_id, slack_channel_id, slack_ts,"
                        + " author_slack_user_id, text, ingested_at)"
                        + " VALUES (?, 'T-restore', 'C-restore', ?, ?, ?, now()) RETURNING id",
                Long.class,
                workspace.getId(),
                ts,
                author,
                text));
    }

    private long waitingSlackEventBy(String team, String author) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                """
                INSERT INTO provider_event
                  (workspace_id, provider, subject, scope_key, delivery_key, about, payload, state, attempt, failures,
                   lease_epoch, available_at)
                VALUES (?, 'slack', ?, 'restore', ?, '{}', convert_to(?, 'UTF8'),
                        'QUEUED', 0, 0, 0, now() + interval '1 day')
                RETURNING id
                """,
                Long.class,
                workspace.getId(),
                "slack." + team + ".C-restore.message",
                UUID.randomUUID().toString(),
                mapper.writeValueAsString(
                        Map.of("team_id", team, "event", Map.of("type", "message", "user", author, "text", "words")))));
    }

    /** The state of the event and the length of its payload. */
    private String eventState(long id) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT state || '/' || length(payload) FROM provider_event WHERE id = ?", String.class, id));
    }

    private long slackMessagesOf(String author) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM slack.message WHERE workspace_id = ? AND author_slack_user_id = ?",
                Long.class,
                workspace.getId(),
                author));
    }

    private List<RepositoryWithdrawnFromWorkspaceEvent> withdrawals(long repositoryId) {
        return events.of(
                RepositoryWithdrawnFromWorkspaceEvent.class,
                event -> event.repositoryIds().contains(repositoryId) ? event.workspaceId() : null,
                workspace.getId());
    }

    private IdentityProvider gitLabProvider() {
        return identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, GITLAB_URL)
                .orElseGet(() ->
                        identityProviders.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, GITLAB_URL)));
    }

    private Place gitLabProject(String path) {
        return StoredWorkFixtures.place(
                jdbc, gitLabProvider(), path, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), "PUBLIC");
    }

    /** A workspace of its own: the test's workspace already holds its one active source-control connection. */
    private Workspace gitLabWorkspace() {
        String slug = "restore-gitlab-" + System.nanoTime();
        gitLabProvider();
        return WorkspaceTestFixtures.persistGitLabWorkspace(
                beans.getBean(WorkspaceRepository.class),
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                GITLAB_URL);
    }

    private List<Long> readersOf(long workspaceId, long item) {
        return fixtureRows
                .queryForList(
                        "SELECT connection_id FROM item_connection WHERE workspace_id=? AND item_id=?",
                        Long.class,
                        workspaceId,
                        item)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** An earlier release recorded the receipt as the entry ID and omitted the connection. */
    private String stoppedProjectRemoved(
            UUID receipt, Workspace gitLabWorkspace, long repositoryId, long nativeId, long itemId) {
        return """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"entryId":"%s","kind":"REPOSITORY_REMOVED",
                  "refs":{"workspaceId":%d,"repositoryId":%d,"itemId":%d,"nativeId":%d}}]}
                """.formatted(receipt, gitLabWorkspace.getId(), repositoryId, itemId, nativeId);
    }

    /** Connects the project to the workspace and indexes it, as the live list does. */
    private long monitorAndIndex(Workspace gitLabWorkspace, Place project) {
        long connected = connectProject(gitLabWorkspace, project);
        syncTargets.reconcileSyncTargetIdentity(connected, project.nativeId(), project.path());
        return connected;
    }

    private long connectProject(Workspace gitLabWorkspace, Place project) {
        return StoredWorkFixtures.connect(
                jdbc, gitLabWorkspace.getId(), WorkspaceTestFixtures.sourceId(gitLabWorkspace.getId()), project);
    }

    private boolean repositoryItemActive(Workspace gitLabWorkspace, Place project) {
        return items.findNative(
                        gitLabWorkspace.getId(),
                        project.serverId(),
                        new ItemKind(ItemKind.GITLAB_PROJECT),
                        Long.toString(project.nativeId()))
                .flatMap(item -> OrganizationJobs.workspace(gitLabWorkspace.getId())
                        .call(() -> items.find(gitLabWorkspace.getId(), item)))
                .map(item -> !item.removed())
                .orElse(false);
    }

    /** An account that the restored identity link ties to the Slack user in the test's Slack team. */
    private long slackAccount(String slackUserId) {
        IdentityProvider provider = identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> identityProviders.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        // A member: the conversation's check names its developer through the workspace's membership.
        long member = member();
        var identity = new Identity();
        identity.setAccount(accounts.getReferenceById(member));
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(slackUserId);
        identity.setProviderTeamId("T-restore");
        identity.setLinkedVia(Identity.LinkedVia.MANUAL);
        identities.saveAndFlush(identity);
        return member;
    }

    private List<Long> threadParticipants(long thread) {
        Long[] participants = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT participant_account_ids FROM slack.thread WHERE id = ?",
                (rs, n) -> (Long[]) rs.getArray(1).getArray(),
                thread));
        return List.of(participants);
    }

    private long slackThread(String threadTs, long participant) {
        var slack = new SlackThreadTestSupport(jdbc, WorkFixtures.active(workspace.getId(), ThreadEvents.THREAD));
        slack.seedChannel(workspace.getId(), "T-restore", "C-restore", "ACTIVE");
        slack.seedThread(workspace.getId(), "C-restore", threadTs, threadTs, 1, "{" + participant + "}");
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM slack.thread WHERE workspace_id = ? AND slack_team_id = 'T-restore'"
                        + " AND slack_channel_id = 'C-restore' AND slack_thread_ts = ?",
                Long.class,
                workspace.getId(),
                threadTs));
    }

    /** Also of a connection that ended, which no reader of the application asks for. */
    private List<Map<String, @Nullable Object>> stoppedProjects(long workspaceId, long connectionId) {
        return PostgreSQLTestContainer.ownerJdbc().queryForList("""
                        SELECT native_id,receipt IS NULL AS spent FROM gitlab.stopped_project
                        WHERE workspace_id=? AND connection_id=? AND NOT included
                        """, workspaceId, connectionId);
    }

    private ActiveGitLabStops.StoppedProjects gitLabStops(Workspace gitLabWorkspace) {
        return stopsOf(gitLabWorkspace.getId()).orElseThrow();
    }

    private Optional<ActiveGitLabStops.StoppedProjects> stopsOf(long workspaceId) {
        return OrganizationJobs.workspace(workspaceId).call(() -> stops.find(workspaceId));
    }

    /** A member of the workspace, standing. */
    private long member() {
        var user = persistUser("restore-member-" + System.nanoTime());
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        return accountId(user);
    }

    private Map<String, @Nullable Object> membership(long account) {
        return fixtureRows.queryForMap(
                "SELECT role_source, left_at FROM membership WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                account);
    }

    /** A fact of the journal, as it is recorded, with the field that names who ended the membership or without it. */
    private String membershipEnded(long account, String endedBy) {
        return """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"MEMBERSHIP_ENDED","recordedAt":"%s","refs":{%s"workspaceId":%d,"accountId":%d}}]}
                """.formatted(Instant.now().truncatedTo(ChronoUnit.MICROS), endedBy, workspace.getId(), account);
    }

    /** A membership end with the marks that the journal recorded with it. */
    private String markedFact(long account, Map<String, Long> marks) {
        return """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"MEMBERSHIP_ENDED","recordedAt":"%s","refs":{"workspaceId":%d,"accountId":%d,"endedBy":"PROVIDER"},"idMarks":%s}]}
                """.formatted(
                        Instant.now().truncatedTo(ChronoUnit.MICROS),
                        workspace.getId(),
                        account,
                        mapper.writeValueAsString(marks));
    }

    private long lastValue(JournalIdSequence sequence) {
        return Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT last_value FROM " + sequence.sequence(), Long.class));
    }

    /**
     * An ID that recovery reaches only through the fact under test: above the margin that recovery adds to the
     * sequence's highest ID.
     */
    private long above(JournalIdSequence sequence) {
        return highest(sequence) + 10 * RecoveryJournal.ID_MARGIN;
    }

    /** The higher of the sequence and the highest ID of its rows: other tests leave rows with fixed IDs above it. */
    private long highest(JournalIdSequence sequence) {
        var high = new EnumMap<JournalIdSequence, Long>(JournalIdSequence.class);
        JournalIdSequence.includeRows(jdbc, high, false);
        OrganizationJobs.workspace(workspace.getId()).run(() -> JournalIdSequence.includeRows(jdbc, high, true));
        return Math.max(lastValue(sequence), high.getOrDefault(sequence, 0L));
    }

    /** The ID that the next new row of the sequence's table takes. */
    private long nextId(JournalIdSequence sequence) {
        return Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT nextval('" + sequence.sequence() + "')", Long.class));
    }

    /** A released dataset's disclosure, as the restore holds it. */
    private UUID disclosure() {
        UUID id = UUID.randomUUID();
        fixtureRows.update("""
                INSERT INTO research_disclosure (id, workspace_id, purpose, schema_name, schema_version, window_from,
                    window_to, cutoff_at, notice_version, research_organization, created_at, content_sha256,
                    participant_count, check_count, problem_count, feedback_count, feedback_excluded_count, use_until)
                VALUES (?, ?, 'RESEARCH_PARTICIPATION', 'hephaestus.research-dataset', 1,
                    TIMESTAMPTZ '2025-12-01T00:00:00Z', TIMESTAMPTZ '2025-12-31T00:00:00Z',
                    TIMESTAMPTZ '2025-12-31T00:00:00Z', 'v1', 'Research organization', TIMESTAMPTZ '2026-01-01T00:00:00Z',
                    ?, 0, 0, 0, 0, 0, TIMESTAMPTZ '2026-06-01T00:00:00Z')
                """, id, workspace.getId(), "b".repeat(64));
        return id;
    }

    private void subject(UUID dataset, String rowKey, long account) {
        fixtureRows.update("""
                INSERT INTO research_disclosure_subject
                    (id, workspace_id, disclosure_id, participant_key, account_id, grant_decision_id)
                VALUES (?, ?, ?, ?, ?, 1)
                """, UUID.randomUUID(), workspace.getId(), dataset, rowKey, account);
    }

    private Map<String, @Nullable Object> subjectState(UUID dataset, String rowKey) {
        return fixtureRows.queryForMap(
                "SELECT removal_reason, removed_at, account_id FROM research_disclosure_subject"
                        + " WHERE disclosure_id = ? AND participant_key = ?",
                dataset,
                rowKey);
    }

    private double unknownReleases() {
        return meters.counter(CoreMetrics.PRIVACY_RECOVERY_RELEASES_WITHOUT_DISCLOSURE)
                .count();
    }

    /** The log events of one recovery. */
    private List<ILoggingEvent> recovering(String content) throws Exception {
        var logger = (Logger) LoggerFactory.getLogger(PersonDataRecovery.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        var research = (Logger) LoggerFactory.getLogger(RecoveryResearchSteps.class);
        research.addAppender(appender);
        try {
            recover(content);
        } finally {
            logger.detachAppender(appender);
            research.detachAppender(appender);
        }
        return List.copyOf(appender.list);
    }

    private static @Nullable Object completionValue(List<ILoggingEvent> events, String key) {
        return events.stream()
                .filter(event -> event.getFormattedMessage().equals("Erasure recovery completed"))
                .flatMap(event -> event.getKeyValuePairs().stream())
                .filter(pair -> pair.key.equals(key))
                .map(pair -> pair.value)
                .findFirst()
                .orElseThrow();
    }

    private void recover(String content) throws Exception {
        Path manifest = Files.writeString(
                directory.resolve("recovery-" + UUID.randomUUID() + ".json"),
                RecoveryTestManifest.owned(mapper, content));
        var environment = new MockEnvironment()
                .withProperty(RuntimeRole.SERVER_PROPERTY, "true")
                .withProperty(ConditionalOnBackgroundWork.PROPERTY, "false");
        try (var context = new GenericApplicationContext()) {
            context.registerBean(
                    PersonDataRecovery.class,
                    () -> new PersonDataRecovery(
                            service,
                            resolver,
                            mapper,
                            environment,
                            new RecoverySteps(
                                    beans.getBean(RestoredDisconnects.class),
                                    beans.getBean(RestoredWorkspacePurges.class),
                                    beans.getBean(RestoredCollectionErasures.class),
                                    new RestoredOwnerContent(
                                            beans.getBean(JdbcTemplate.class),
                                            new TransactionTemplate(transactions),
                                            beans.getBeanProvider(RestoredRecordDeletions.class).stream()
                                                    .toList()),
                                    beans.getBean(RestoredSessionDeletions.class),
                                    beans.getBean(RestoredSlackChannelErasures.class),
                                    beans.getBean(RestoredSlackMessageChanges.class),
                                    beans.getBean(RestoredAccounts.class),
                                    beans.getBean(RestoredNotificationPreferences.class),
                                    new RecoveryPeople(
                                            resolver,
                                            beans.getBean(Removals.class),
                                            beans.getBean(RestoredPeople.class))),
                            new RecoveryWorkspaceSteps(
                                    beans.getBean(RestoredWorkspacePurges.class),
                                    beans.getBean(RestoredSlackParticipants.class),
                                    beans.getBean(RestoredRepositoryRemovals.class),
                                    beans.getBean(RestoredMemberships.class),
                                    beans.getBean(RestoredNamespaceErasures.class)),
                            new RecoveryResearchSteps(
                                    beans.getBean(RestoredResearch.class), beans.getBean(MeterRegistry.class)),
                            new RecoveryJournal(
                                    beans.getBean(JdbcTemplate.class),
                                    new TransactionTemplate(transactions),
                                    beans.getBean(PrivacyJournalShipping.class),
                                    mapper,
                                    beans.getBean(OrganizationJobs.class),
                                    beans.getBean(OrganizationErasure.class)),
                            new RestoredPersonErasures(
                                    service,
                                    beans.getBean(JdbcTemplate.class),
                                    beans.getBean(AccountDeletion.class),
                                    new TransactionTemplate(transactions),
                                    beans.getBean(RestoredPeople.class)),
                            beans.getBeanProvider(RestrictedRowRepair.class)
                                    .orderedStream()
                                    .toList(),
                            new PersonDataRecoveryProperties(manifest.toString())));
            context.refresh();
            assertThat(context.getBean(PersonDataRecovery.class).isRunning()).isTrue();
        }
    }

    private ConnectionState state() {
        return connections.findById(connection.getId()).orElseThrow().getState();
    }

    private String status() {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT status FROM workspace WHERE id = ?", String.class, workspace.getId()));
    }

    private int memberships() {
        Integer count = fixtureRows.queryForObject(
                "SELECT count(*) FROM membership WHERE workspace_id = ?", Integer.class, workspace.getId());
        return count == null ? 0 : count;
    }

    private ConnectionStrategy strategy(IntegrationKind kind) {
        return strategies.require(kind);
    }

    /**
     * Every row of one workspace as a backup holds it: the workspace row and each row that carries its workspace, as
     * every workspace-owned table does. A removal at a provider that the erasure recorded is global, so the restore also
     * deletes the repairs that the workspace's links name and the backup did not hold. The journal loses every row
     * written after the backup, as a real restore does, so a replay record from an earlier recovery is gone too.
     */
    private record Backup(
            JdbcTemplate jdbc,
            long workspaceId,
            Map<String, List<Map<String, @Nullable Object>>> rows,
            Set<String> generated,
            long journalThrough) {

        /** As the owner of the schema: the row policies hide the rows of some tables from the application. */
        static Backup of(JdbcTemplate jdbc, long workspaceId) {
            var database = PostgreSQLTestContainer.ownerJdbc();
            var generated = jdbc.queryForList("""
                    SELECT CASE table_schema WHEN 'public' THEN '' ELSE table_schema || '.' END || table_name || '.' || column_name
                      FROM information_schema.columns WHERE is_generated = 'ALWAYS'
                    """, String.class).stream()
                    .map(Objects::requireNonNull)
                    .collect(Collectors.toUnmodifiableSet());
            var rows = new LinkedHashMap<String, List<Map<String, @Nullable Object>>>();
            rows.put("workspace", database.queryForList("SELECT * FROM workspace WHERE id = ?", workspaceId));
            for (String table : DatabaseTestUtils.workspaceTables(jdbc)) {
                rows.put(
                        table,
                        database.queryForList("SELECT * FROM " + table + " WHERE workspace_id = ?", workspaceId));
            }
            long journalThrough = Objects.requireNonNull(
                    jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM privacy_journal", Long.class));
            return new Backup(jdbc, workspaceId, rows, generated, journalThrough);
        }

        /** The same backup, with the rows of one table as a later backup holds them. */
        Backup with(String table, List<Map<String, @Nullable Object>> tableRows) {
            var changed = new LinkedHashMap<>(rows);
            changed.put(table, tableRows);
            return new Backup(jdbc, workspaceId, changed, generated, journalThrough);
        }

        void restore() throws SQLException {
            var held = Objects.requireNonNull(rows.get("provider_resource_operation_owner")).stream()
                    .map(row -> row.get("operation_id"))
                    .toList();
            var administrator = PostgreSQLTestContainer.administrator();
            try (var session = DriverManager.getConnection(
                    administrator.jdbcUrl(), administrator.username(), administrator.password())) {
                session.setAutoCommit(false);
                var restore = new JdbcTemplate(new SingleConnectionDataSource(session, true));
                restore.execute("SET LOCAL session_replication_role = replica");
                restore.execute(
                        "SET LOCAL search_path TO " + jdbc.queryForObject("SELECT current_schema()", String.class));
                for (UUID recorded : restore
                        .queryForList(
                                "SELECT operation_id FROM provider_resource_operation_owner WHERE workspace_id = ?",
                                UUID.class,
                                workspaceId)
                        .stream()
                        .map(Objects::requireNonNull)
                        .toList()) {
                    if (!held.contains(recorded))
                        restore.update("DELETE FROM provider_resource_operation WHERE id = ?", recorded);
                }
                restore.update("DELETE FROM privacy_journal WHERE id > ?", journalThrough);
                for (var table : rows.entrySet()) {
                    String key = table.getKey().equals("workspace") ? "id" : "workspace_id";
                    restore.update("DELETE FROM " + table.getKey() + " WHERE " + key + " = ?", workspaceId);
                    for (var row : table.getValue()) insert(restore, table.getKey(), row, generated);
                }
                session.commit();
            }
        }

        /** A generated column is computed again from the restored row, as a restore does. */
        private static void insert(
                JdbcTemplate restore, String table, Map<String, @Nullable Object> row, Set<String> generated) {
            var stored = row.entrySet().stream()
                    .filter(column -> !generated.contains(table + "." + column.getKey()))
                    .toList();
            var columns =
                    String.join(", ", stored.stream().map(Map.Entry::getKey).toList());
            var values = String.join(", ", stored.stream().map(column -> "?").toList());
            restore.update(
                    "INSERT INTO " + table + " (" + columns + ") OVERRIDING SYSTEM VALUE VALUES (" + values + ")",
                    stored.stream().map(Map.Entry::getValue).toArray());
        }
    }
}
