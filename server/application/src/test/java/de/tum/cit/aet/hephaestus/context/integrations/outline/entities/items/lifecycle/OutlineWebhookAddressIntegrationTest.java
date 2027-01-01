package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrar;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookClient.Subscription;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookSetup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A copy of the database at its own address holds the subscription and the key of the installation that it was copied
 * from. The check runs with the real coordination, and only Outline is a fake.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class OutlineWebhookAddressIntegrationTest extends BaseIntegrationTest {
    private static final String OLD_ORIGIN = "https://original.example.test";
    private static final String OUTLINE = "https://outline.example.test";

    @Autowired
    private WebhookRegistrar registrar;

    @Autowired
    private OutlineWebhookSetup setup;

    @Autowired
    private OutlineWebhookClient client;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionWebhooks webhooks;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PublicApiUrls urls;

    /** Outline's subscriptions, from id to URL. */
    private final Map<String, String> outline = new ConcurrentHashMap<>();

    private Connection connection;
    private long workspaceId;

    @BeforeEach
    void setUp() {
        PublicAddressRows.belongTo(jdbc, urls);
        connection = connect();
        workspaceId = connection.getWorkspaceId();
        when(client.listWebhookSubscriptions(anyString(), anyString()))
                .thenAnswer(call -> outline.entrySet().stream()
                        .map(subscription ->
                                new Subscription(subscription.getKey(), null, subscription.getValue(), true))
                        .toList());
        when(client.createWebhookSubscription(any(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> {
                    String id = "subscription-" + UUID.randomUUID();
                    outline.put(id, call.getArgument(3));
                    return id;
                });
    }

    @AfterEach
    void forgetOutline() {
        reset(client);
    }

    private void check(long workspace) {
        OrganizationJobs.workspace(workspace).run(() -> registrar.check(workspace, setup, true, Duration.ofMinutes(1)));
    }

    @Test
    void shouldShowASubscriptionAtAnotherPublicAddressUntilItIsDeletedInOutline() {
        String live = "subscription-" + UUID.randomUUID();
        WebhookSet copied = ConnectionWebhookFixtures.subscription(live, "key/route");
        ConnectionWebhookFixtures.store(transactions, connections, webhooks, workspaceId, connection.getId(), copied);
        outline.put(live, OLD_ORIGIN + "/webhooks/outline/key/route");

        check(workspaceId);

        assertThat(problems()).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
        assertThat(held()).isEqualTo(copied);
        assertThat(outline).containsOnlyKeys(live);
        verify(client, never()).createWebhookSubscription(any(), any(), any(), any(), any(), any());
        verify(client, never()).deleteWebhookSubscription(any(), any(), any());

        outline.clear();
        check(workspaceId);

        assertThat(problems()).isEmpty();
        assertThat(outline.keySet()).containsExactlyElementsOf(ConnectionWebhookFixtures.nativeIds(held()));
    }

    /** One changed subscription says nothing about the installation, so every other workspace goes on. */
    @Test
    void shouldKeepTheStoredAddressAndRegisterForAnotherWorkspaceWhenOneSubscriptionPostsElsewhere() {
        String changed = "subscription-" + UUID.randomUUID();
        WebhookSet stored = ConnectionWebhookFixtures.subscription(changed, "key/route");
        ConnectionWebhookFixtures.store(transactions, connections, webhooks, workspaceId, connection.getId(), stored);
        outline.put(changed, OLD_ORIGIN + "/webhooks/outline/key/route");
        String address = PublicAddressRows.stored(jdbc);
        Connection other = connect();

        check(workspaceId);
        check(other.getWorkspaceId());

        assertThat(PublicAddressRows.stored(jdbc)).isEqualTo(address);
        assertThat(held()).isEqualTo(stored);
        assertThat(ConnectionWebhookFixtures.nativeIds(webhooks.find(other.getWorkspaceId(), other.getId())))
                .singleElement()
                .satisfies(created -> assertThat(outline).containsOnlyKeys(changed, created));
    }

    @Test
    void shouldReplaceTheSubscriptionAtTheOldAddressAfterTheConfirmedMove() {
        String old = "subscription-" + UUID.randomUUID();
        WebhookSet stored = ConnectionWebhookFixtures.subscription(old, "key/route");
        ConnectionWebhookFixtures.store(transactions, connections, webhooks, workspaceId, connection.getId(), stored);
        outline.put(old, OLD_ORIGIN + "/webhooks/outline/key/route");
        PublicAddressRows.becomeUndecided(jdbc, urls);

        check(workspaceId);

        assertThat(PublicAddressRows.stored(jdbc))
                .as("the subscription decides")
                .isEqualTo(OLD_ORIGIN);
        assertThat(held()).isEqualTo(stored);
        assertThat(outline).containsOnlyKeys(old);

        PublicAddressRows.confirmMove(jdbc, urls);
        check(workspaceId);

        assertThat(ConnectionWebhookFixtures.nativeIds(held()))
                .singleElement()
                .satisfies(created -> assertThat(outline.get(created))
                        .startsWith(urls.originUri("/webhooks/outline/").toString()));
        assertThat(problems()).isEmpty();
    }

    private Connection connect() {
        return Objects.requireNonNull(transactions.execute(status -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                    "outline-address-" + UUID.randomUUID().toString().substring(0, 8)));
            workspaces.flush();
            var starting = ConnectionFixtures.outline(workspace.getId(), OUTLINE, "team-" + workspace.getId());
            starting.setCredentials(new BearerToken("outline-token", null), converter);
            ConnectionFixtures.reachState(starting, ConnectionState.ACTIVE);
            return connections.saveAndFlush(starting);
        }));
    }

    private Set<ConnectionProblemType> problems() {
        return ConnectionFixtures.problemsOf(connections
                .findByIdAndWorkspaceId(connection.getId(), workspaceId)
                .orElseThrow());
    }

    private WebhookSet held() {
        return webhooks.find(workspaceId, connection.getId());
    }
}
