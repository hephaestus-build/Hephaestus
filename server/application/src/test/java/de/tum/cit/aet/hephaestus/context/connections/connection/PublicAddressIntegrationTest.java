package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.PublicAddressAdminController.ConfirmPublicAddressRequestDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.PublicAddressAdminController.PublicAddressDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Which address a start stores, who may confirm another one or hold changes, and what each decision records. */
class PublicAddressIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String URI = "/admin/settings/public-address";
    private static final String OLD = "https://old.example.org";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private PublicAddressStartup startup;

    @Autowired
    private InstanceWebhooks installation;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionWebhooks webhooks;

    @Autowired
    private PublicApiUrls urls;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private long adminId;

    @BeforeEach
    void anInstanceAdmin() {
        adminId = Objects.requireNonNull(persistInstanceAdmin("Address admin").getId());
    }

    @Test
    void shouldStoreTheConfiguredAddressOnceWhenNothingIsStored() {
        assertThat(installation.providerChangesAllowed()).as("no row").isFalse();

        assertThat(installation.isUndecided()).isFalse();
        assertThat(get().state()).isEqualTo(ProviderChangesState.ADDRESS_UNKNOWN);
        assertThat(get().etag()).isEqualTo("\"0\"");
        installation.decideBy(OLD);
        assertThat(installation.isUndecided()).isFalse();

        startup.storeAddress();

        PublicAddressDTO stored = get();
        assertThat(stored.state()).isEqualTo(ProviderChangesState.ALLOWED);
        assertThat(stored.storedAddress()).isEqualTo(stored.configuredAddress());
        assertThat(stored.confirmedAt()).isNull();
        assertThat(installation.providerChangesAllowed()).isTrue();

        startup.storeAddress();

        assertThat(get()).as("a repeat changes nothing").isEqualTo(stored);
    }

    @Test
    void shouldLeaveTheDecisionToTheFirstRecordedWebhookAtTheStart() {
        recordAWebhook();

        transactions.executeWithoutResult(status -> {
            assertThat(fixtureRows.queryForObject("SELECT current_user", String.class))
                    .isEqualTo("hephaestus_app");
            assertThat(fixtureRows.queryForObject("SELECT public.current_owner_workspace()", Long.class))
                    .isNull();
            startup.storeAddress();
        });

        assertThat(get().storedAddress()).isNull();
        assertThat(get().state()).isEqualTo(ProviderChangesState.ADDRESS_UNKNOWN);
        assertThat(installation.isUndecided()).isTrue();
        assertThat(installation.providerChangesAllowed()).isFalse();

        installation.decideBy(OLD + "/webhooks/outline/key/route");
        installation.decideBy(urls.originUri("/webhooks/outline/key/route").toString());

        assertThat(get().storedAddress()).as("the first webhook decides").isEqualTo(OLD);
        assertThat(get().state()).isEqualTo(ProviderChangesState.ADDRESS_CHANGED);
        assertThat(installation.recognizes(OLD + "/webhooks/outline/key/route")).isFalse();

        confirmed(get());

        assertThat(installation.recognizes(OLD + "/webhooks/outline/key/route")).isTrue();
        held();
        assertThat(installation.recognizes(OLD + "/webhooks/outline/key/route")).isFalse();
    }

    @Test
    void shouldKeepTheDecisionOfTheReplicaThatReadAWebhookFirst() throws Exception {
        PublicAddressRows.becomeUndecided(jdbc, urls);
        var other = HeldTransaction.holdIn(transactions, jdbc, () -> installation.decideBy(OLD));

        var second = CompletableFuture.runAsync(
                () -> installation.decideBy(urls.originUri("").toString()));
        other.commitAfter(second);
        second.get();

        assertThat(get().storedAddress()).isEqualTo(OLD);
    }

    @Test
    void shouldKeepAHoldThatCommitsWhileAWebhookDecides() throws Exception {
        PublicAddressRows.becomeUndecided(jdbc, urls);
        var hold = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.update(
                        "UPDATE connection_public_address SET provider_changes_held = TRUE, version = version + 1"
                                + " WHERE id = 1"));

        var decision = CompletableFuture.runAsync(
                () -> installation.decideBy(urls.originUri("").toString()));
        hold.commitAfter(decision);
        decision.get();

        assertThat(get().state()).isEqualTo(ProviderChangesState.HELD);
        assertThat(get().storedAddress()).isNull();
    }

    @Test
    void shouldKeepAnotherStoredAddressAndAHoldAtTheStart() {
        PublicAddressRows.store(jdbc, OLD);
        startup.storeAddress();
        assertThat(get().storedAddress()).isEqualTo(OLD);
        assertThat(get().state()).isEqualTo(ProviderChangesState.ADDRESS_CHANGED);
        assertThat(installation.providerChangesAllowed()).isFalse();

        fixtureRows.update(
                "UPDATE connection_public_address SET public_address = NULL, provider_changes_held = TRUE WHERE id = 1");
        startup.storeAddress();

        assertThat(get().storedAddress()).isNull();
        assertThat(get().state()).isEqualTo(ProviderChangesState.HELD);
        assertThat(installation.providerChangesAllowed()).isFalse();
    }

    @Test
    void shouldKeepTheAddressOfTheServerThatStoredFirstWhenTwoStartAtOnce() throws Exception {
        fixtureRows.update("INSERT INTO connection_public_address (id) VALUES (1)");
        // The other server has another address, so the row shows which of the two stored it.
        var other = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.update(
                        "UPDATE connection_public_address SET public_address = ?, version = version + 1"
                                + " WHERE id = 1 AND public_address IS NULL AND NOT provider_changes_held",
                        OLD));

        var second = CompletableFuture.runAsync(startup::storeAddress);
        other.commitAfter(second);
        second.get();

        assertThat(get().storedAddress()).isEqualTo(OLD);
        assertThat(fixtureRows.queryForObject("SELECT version FROM connection_public_address WHERE id = 1", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void shouldKeepAHoldThatCommitsWhileAServerStarts() throws Exception {
        fixtureRows.update("INSERT INTO connection_public_address (id) VALUES (1)");
        var hold = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.update(
                        "UPDATE connection_public_address SET provider_changes_held = TRUE, version = version + 1"
                                + " WHERE id = 1"));

        var start = CompletableFuture.runAsync(startup::storeAddress);
        hold.commitAfter(start);
        start.get();

        assertThat(get().state()).isEqualTo(ProviderChangesState.HELD);
        assertThat(get().storedAddress()).isNull();
    }

    @Test
    void shouldKeepTheAddressRevisionWhenAnotherAdminChangesSilentMode() {
        PublicAddressRows.store(jdbc, OLD);
        PublicAddressDTO read = get();
        var otherAdmin = Objects.requireNonNull(
                persistOrganizationAdmin("Silent mode admin").getId());
        var token = "mock-jwt-organization-admin-" + otherAdmin;
        var silentRevision = webTestClient
                .patch()
                .uri("/admin/settings/silent-mode")
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(Map.of("engaged", true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class)
                .returnResult()
                .getResponseHeaders()
                .getETag();

        assertThat(confirmed(read).state()).isEqualTo(ProviderChangesState.ALLOWED);
        PublicAddressDTO hold = held();
        assertThat(hold.state()).isEqualTo(ProviderChangesState.HELD);
        webTestClient
                .patch()
                .uri("/admin/settings/silent-mode")
                .headers(headers -> headers.setBearerAuth(token))
                .header(HttpHeaders.IF_MATCH, Objects.requireNonNull(silentRevision))
                .bodyValue(Map.of("engaged", false))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.engaged")
                .isEqualTo(false);
        assertThat(get()).isEqualTo(hold);
    }

    @Test
    void shouldAllowProviderChangesAfterTheConfirmationAndRecordIt() {
        PublicAddressRows.store(jdbc, OLD);
        PublicAddressDTO read = get();

        PublicAddressDTO confirmed = confirmed(read);

        assertThat(confirmed.state()).isEqualTo(ProviderChangesState.ALLOWED);
        assertThat(confirmed.storedAddress()).isEqualTo(read.configuredAddress());
        assertThat(confirmed.confirmedAt()).isNotNull().isEqualTo(get().confirmedAt());
        assertThat(confirmed.etag()).isNotEqualTo(read.etag());
        assertThat(installation.providerChangesAllowed()).isTrue();
        assertThat(events("PUBLIC_ADDRESS_CONFIRMED"))
                .containsExactly("{\"address\":\"" + read.configuredAddress() + "\",\"previousAddress\":\"" + OLD
                        + "\",\"previousState\":\"ADDRESS_CHANGED\"}");

        assertThat(confirmed(confirmed)).as("a repeat changes nothing").isEqualTo(confirmed);
        AuditedRequestCheck.acceptUnchanged(PublicAddressAdminController.class, "confirm");
        assertThat(events("PUBLIC_ADDRESS_CONFIRMED")).hasSize(1);
    }

    @Test
    void shouldHoldChangesUntilTheNextConfirmation() {
        PublicAddressRows.belongTo(jdbc, urls);

        PublicAddressDTO held = held();
        assertThat(held.state()).isEqualTo(ProviderChangesState.HELD);
        assertThat(held.storedAddress()).isEqualTo(held.configuredAddress());
        assertThat(installation.providerChangesAllowed()).isFalse();
        assertThat(meters.get(ConnectionMetricNames.PROVIDER_CHANGES_STOPPED)
                        .gauge()
                        .value())
                .isEqualTo(1);

        assertThat(held()).as("a repeat keeps the hold").isEqualTo(held);
        AuditedRequestCheck.acceptUnchanged(PublicAddressAdminController.class, "hold");
        assertThat(events("PROVIDER_CHANGES_HELD")).containsExactly("{\"previousState\":\"ALLOWED\"}");

        assertThat(confirmed(held).state()).isEqualTo(ProviderChangesState.ALLOWED);
        assertThat(installation.providerChangesAllowed()).isTrue();
        assertThat(meters.get(ConnectionMetricNames.PROVIDER_CHANGES_STOPPED)
                        .gauge()
                        .value())
                .isZero();
    }

    @Test
    void shouldRefuseAConfirmationOfAnotherAddressAStaleOneAndOneWithoutARevision() {
        PublicAddressRows.store(jdbc, OLD);
        PublicAddressDTO read = get();

        for (String other : List.of(OLD, "not a url", read.configuredAddress() + ".example.org"))
            confirm(admin(), read.etag(), other).expectStatus().isEqualTo(409).expectBody(Void.class);
        confirm(admin(), read.etag(), " ").expectStatus().isBadRequest().expectBody(Void.class);
        confirm(admin(), read.etag(), "https://example.org/" + "a".repeat(600))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        confirm(admin(), null, read.configuredAddress())
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
        assertThat(get()).isEqualTo(read);

        // The admin decided on a state that a hold replaced.
        held();
        confirm(admin(), read.etag(), read.configuredAddress())
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);

        assertThat(get().state()).isEqualTo(ProviderChangesState.HELD);
        assertThat(events("PUBLIC_ADDRESS_CONFIRMED")).isEmpty();
    }

    @Test
    void shouldRefuseTheConfirmationThatWaitedForAHold() throws Exception {
        PublicAddressRows.store(jdbc, OLD);
        PublicAddressDTO read = get();
        var hold = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.update(
                        "UPDATE connection_public_address SET provider_changes_held = TRUE, version = version + 1"
                                + " WHERE id = 1"));

        var confirmation = CompletableFuture.supplyAsync(() -> confirm(admin(), read.etag(), read.configuredAddress())
                .expectBody(Void.class)
                .returnResult()
                .getStatus()
                .value());
        hold.commitAfter(confirmation);

        assertThat(confirmation.get()).isEqualTo(412);
        assertThat(get().state()).isEqualTo(ProviderChangesState.HELD);
    }

    @Test
    void shouldRefuseEveryoneButAnInstanceAdmin() {
        PublicAddressRows.store(jdbc, OLD);
        PublicAddressDTO read = get();
        long memberId = Objects.requireNonNull(persistAccount("Plain member").getId());
        long workspaceAdminId =
                Objects.requireNonNull(persistAccount("Workspace admin").getId());
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("address-" + UUID.randomUUID()));
        fixtureRows.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'ADMIN', 'PERSON')",
                workspace.getId(),
                workspaceAdminId);

        webTestClient.get().uri(URI).exchange().expectStatus().isUnauthorized().expectBody(Void.class);
        webTestClient
                .post()
                .uri(URI + "/hold")
                .headers(TestAuthUtils.withCsrf(TestAuthUtils.fetchCsrfToken(webTestClient)))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        for (long accountId : new long[] {memberId, workspaceAdminId}) {
            String token = "mock-jwt-member-" + accountId;
            webTestClient
                    .get()
                    .uri(URI)
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            confirm(token, read.etag(), read.configuredAddress())
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            hold(token).expectStatus().isForbidden().expectBody(Void.class);
        }

        assertThat(get()).isEqualTo(read);
    }

    @Test
    void shouldChangeNothingWhenTheAuditTrailCannotRecordTheDecision() {
        PublicAddressRows.store(jdbc, OLD);
        PublicAddressDTO read = get();
        JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("""
                CREATE FUNCTION refuse_address_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.event_type IN ('PUBLIC_ADDRESS_CONFIRMED', 'PROVIDER_CHANGES_HELD')
                    THEN RAISE EXCEPTION 'test refuses the address audit'; END IF;
                    RETURN NEW;
                END $$
                """);
        owner.execute("CREATE TRIGGER refuse_address_audit BEFORE INSERT ON auth_event"
                + " FOR EACH ROW EXECUTE FUNCTION refuse_address_audit()");
        try {
            confirm(admin(), read.etag(), read.configuredAddress())
                    .expectStatus()
                    .is5xxServerError()
                    .expectBody(Void.class);
            hold(admin()).expectStatus().is5xxServerError().expectBody(Void.class);
        } finally {
            owner.execute("DROP TRIGGER refuse_address_audit ON auth_event");
            owner.execute("DROP FUNCTION refuse_address_audit()");
        }

        assertThat(get()).isEqualTo(read);
    }

    private void recordAWebhook() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("address-" + UUID.randomUUID()));
        var connection = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://outline.example.test", "address"));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long connectionId = Objects.requireNonNull(connections.save(connection).getId());
        ConnectionWebhookFixtures.store(
                transactions,
                connections,
                webhooks,
                workspace.getId(),
                connectionId,
                ConnectionWebhookFixtures.subscription("subscription", "key/route"));
    }

    private List<@Nullable String> events(String type) {
        return fixtureRows.queryForList(
                "SELECT details FROM auth_event WHERE event_type = ? AND acting_account_id = ? AND result = 'SUCCESS'"
                        + " ORDER BY id",
                String.class,
                type,
                adminId);
    }

    private String admin() {
        return "mock-jwt-admin-" + adminId;
    }

    private PublicAddressDTO get() {
        return body(webTestClient
                .get()
                .uri(URI)
                .headers(headers -> headers.setBearerAuth(admin()))
                .exchange());
    }

    private PublicAddressDTO confirmed(PublicAddressDTO read) {
        return body(confirm(admin(), read.etag(), read.configuredAddress()));
    }

    private PublicAddressDTO held() {
        return body(hold(admin()));
    }

    private static PublicAddressDTO body(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectBody(PublicAddressDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec confirm(String token, @Nullable String etag, String address) {
        return webTestClient
                .put()
                .uri(URI)
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    if (etag != null) headers.set(HttpHeaders.IF_MATCH, etag);
                })
                .bodyValue(new ConfirmPublicAddressRequestDTO(address))
                .exchange();
    }

    private WebTestClient.ResponseSpec hold(String token) {
        return webTestClient
                .post()
                .uri(URI + "/hold")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }
}
