package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabServers;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LiveGitLabTest;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Real GitLab webhook delivery, end to end: GitLab sends its own asynchronous events to the connection route of this
 * server, the receiver stores them in the provider event inbox, and the consumer mirrors the work. Nothing is replayed
 * and no sync runs in between. {@code HEPHAESTUS_LIVE_GITLAB_WEBHOOK_HOST} is this test JVM's address on the GitLab
 * fixture's network.
 *
 * <p>GitLab CE has no group webhooks: they are a Premium and Ultimate feature. Hephaestus registers a group webhook, so on
 * CE this proof creates a project webhook to the same signed connection route, and it does not prove that registration.
 */
@LiveGitLabTest
class GitLabWebhookDeliveryLiveTest extends BaseIntegrationTest {

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private GitLabServers gitlab;

    @Autowired
    private GitLabWebhookSecretToken webhookSecretToken;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private GitLabProjectSyncService projects;

    @Autowired
    private ProjectRepository projectRows;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionWebhooks connectionWebhooks;

    @Autowired
    private TransactionTemplate transactions;

    @LocalServerPort
    private int port;

    private @Nullable Long workspaceId;
    private @Nullable Long projectId;

    @UnboundEntryPoint
    @Test
    void shouldMirrorTheIssueAndMergeRequestThatGitLabDeliversToTheConnectionRoute() throws Exception {
        String host = Objects.requireNonNull(System.getenv("HEPHAESTUS_LIVE_GITLAB_WEBHOOK_HOST"));
        try (var fixture = new GitLabWebhookFixture(mapper)) {
            fixture.create();
            assertThat(gitlab.require(null)).isEqualTo(fixture.server());
            long connectionId = connect(fixture);
            long project = Objects.requireNonNull(projectId);
            long workspace = Objects.requireNonNull(workspaceId);
            UUID registration = UUID.randomUUID();
            UUID hook = UUID.randomUUID();
            var issued = webhookSecretToken.issue(new GitLabWebhookRoute(
                    connectionId, workspace, fixture.server(), fixture.groupId(), registration, hook, null));
            String target = host + ":" + port;
            fixture.allowLocal(target);
            long nativeHook = fixture.hook(
                    "http://" + target + GitLabWebhookSignatureVerifier.PATH_PREFIX + connectionId + "/"
                            + issued.keyId() + "/" + issued.routeId(),
                    issued.token());
            // The receiver admits only the webhook that the connection holds.
            ConnectionWebhookFixtures.store(
                    transactions,
                    connections,
                    connectionWebhooks,
                    workspace,
                    connectionId,
                    ConnectionWebhookFixtures.group(
                            registration, new Hook(hook, null, Long.toString(nativeHook), null)));
            Instant before = Instant.now();
            String subjectPrefix = "gitlab.?connection." + connectionId + ".";

            String issueTitle = "Webhook proof issue " + fixture.groupPath();
            assertThat(title(project, "issue", 1))
                    .as("absent before GitLab sends it")
                    .isNull();
            var issue = fixture.issue(issueTitle);
            awaitMirrored(project, "issue", issue.iid(), issueTitle);
            assertDelivered(fixture, workspace, hook, subjectPrefix + "issue", "Issue Hook", issue.id());

            var mergeRequest = fixture.mergeRequest("Webhook proof merge request");
            String retitled = "Webhook proof merge request, retitled";
            fixture.retitleMergeRequest(mergeRequest.iid(), retitled);
            awaitMirrored(project, "merge_request", mergeRequest.iid(), retitled);
            assertDelivered(
                    fixture, workspace, hook, subjectPrefix + "merge_request", "Merge Request Hook", mergeRequest.id());

            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM sync_job WHERE workspace_id = ? AND created_at >= ?",
                            Long.class,
                            workspace,
                            Timestamp.from(before)))
                    .as("the work arrived by webhook, not by a sync")
                    .isZero();
            assertThat(fixture.version()).isNotBlank();
        }
    }

    /** An active GitLab connection on a new workspace, with the probe project synced and monitored. */
    private long connect(GitLabWebhookFixture fixture) {
        if (providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, fixture.server())
                .isEmpty()) providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, fixture.server()));
        Workspace workspace = WorkspaceTestFixtures.activeWorkspace(fixture.groupPath());
        workspace.setAccountLogin(fixture.groupPath());
        workspace = workspaces.saveAndFlush(workspace);
        workspaceId = workspace.getId();
        var config = new GitLabConfig(fixture.server(), fixture.groupId(), null);
        var connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, config);

        connection.setCredentials(new BearerToken(fixture.token(), null), converter);
        connection = connections.saveAndFlush(connection);
        ConnectionFixtures.connect(connectionLifecycle, connection);
        Project project = projects.syncProject(workspace.getId(), fixture.server(), fixture.projectPath())
                .orElseThrow();
        projectId = project.getId();
        connected.saveAndFlush(ConnectedProjectFixtures.connected(workspace.getId(), project));
        return Objects.requireNonNull(connection.getId());
    }

    /** Claims stored events as a running server does, until the mirror holds the work under {@code title}. */
    private void awaitMirrored(long project, String table, int iid, String title) {
        await().atMost(Duration.ofSeconds(120))
                .pollInterval(Duration.ofSeconds(1))
                .untilAsserted(() -> {
                    while (consumer.claimAndHandle()) {
                        // Handle what is due before the next look.
                    }
                    assertThat(title(project, table, iid)).isEqualTo(title);
                });
    }

    private @Nullable String title(long project, String table, int iid) {
        return jdbc
                .query(
                        "SELECT title FROM gitlab.%s WHERE project_id = ? AND iid = ?".formatted(table),
                        (row, index) -> row.getString(1),
                        project,
                        iid)
                .stream()
                .findFirst()
                .orElse(null);
    }

    /**
     * The inbox handled a delivery from this webhook, and GitLab recorded that the receiver accepted one of {@code
     * objectId}. The verified hook ID ties the stored row to the webhook. The row keeps no content of the work.
     */
    private void assertDelivered(
            GitLabWebhookFixture fixture, long workspace, UUID hook, String subject, String event, long objectId)
            throws Exception {
        var stored = jdbc.queryForList(
                "SELECT state, sender->>'hook' AS hook, octet_length(payload) AS bytes"
                        + " FROM provider_event WHERE workspace_id = ? AND subject = ?",
                workspace,
                subject);
        assertThat(stored).as("a handled inbox row for %s", subject).anySatisfy(row -> {
            assertThat(row.get("state")).isEqualTo("DONE");
            assertThat(row.get("bytes")).isEqualTo(0);
            assertThat(row.get("hook")).isEqualTo(hook.toString());
        });
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            JsonNode accepted = null;
            for (JsonNode delivery : fixture.deliveries()) {
                if (event.equals(delivery.path("request_headers")
                                .path("X-Gitlab-Event")
                                .asString())
                        && delivery.path("request_data")
                                        .path("object_attributes")
                                        .path("id")
                                        .asLong()
                                == objectId
                        && delivery.path("response_status").asString().startsWith("2")) {
                    accepted = delivery;
                }
            }
            assertThat(accepted)
                    .as("GitLab's record of an accepted %s delivery", event)
                    .isNotNull();
        });
    }

    @AfterEach
    void removeOnlyThisTestsLocalMirror() {
        Long workspace = workspaceId;
        if (workspace != null)
            purgeIdle(lifecycle, workspaces.findById(workspace).orElseThrow().getWorkspaceSlug());
        Long project = projectId;
        if (project != null) projectRows.deleteById(project);
    }
}
