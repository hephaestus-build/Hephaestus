package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.IntegrationAppDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.RegisterAppDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webclient.WebClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

@Import(FigmaInboundDeliveryIntegrationTest.RecordedFile.class)
class FigmaInboundDeliveryIntegrationTest extends InboundDeliveryContract {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant START = Instant.parse("2026-03-05T13:00:00Z");
    private final UUID registration = UUID.randomUUID();
    private final UUID selection = UUID.randomUUID();
    private final UUID hook = UUID.randomUUID();

    @Autowired
    private AppRegistrations apps;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private RecordedFile file;

    @Value("${hephaestus.connections.webhook.signing-key}")
    private String presentKey;

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordedFile {
        private volatile int version;

        @Bean
        WebClientCustomizer answers() {
            return builder -> builder.filter((request, next) -> {
                if (!"api.figma.com".equals(request.url().getHost())) return next.exchange(request);
                assertThat(request.method().name()).isEqualTo("GET");
                String body = switch (request.url().getPath()) {
                    case "/v1/me" -> """
                            {"id":"writer"}
                            """;
                    case "/v1/files/abc123/meta" -> """
                            {"file":{"name":"Checkout","editorType":"figma","version":"%d","last_touched_at":"%s"}}
                            """.formatted(version, START.plusSeconds(version));
                    default -> throw new AssertionError("Unexpected Figma request");
                };
                return Mono.just(ClientResponse.create(HttpStatus.OK).body(body).build());
            });
        }
    }

    @Override
    IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    Connection connection(Workspace workspace) {
        long admin = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Figma admin")).getId());
        var registered = new AtomicReference<IntegrationAppDTO>();
        WorkspaceRequest.run(
                admin,
                workspace,
                WorkspaceRole.ADMIN,
                // The organization has one app for Figma, and an earlier test can have registered it.
                () -> registered.set(apps.list(workspace.getId()).apps().stream()
                        .filter(app -> "FIGMA".equals(app.kind()))
                        .findFirst()
                        .orElseGet(() -> apps.create(
                                workspace.getId(),
                                new RegisterAppDTO(
                                        "FIGMA",
                                        FigmaApi.ORIGIN.toASCIIString(),
                                        "client",
                                        UUID.randomUUID().toString(),
                                        null,
                                        null,
                                        null)))));
        var app = registered.get();
        var row = connection(workspace, new FigmaConfig(app.id(), "writer", false, null));
        row.setCredentials(
                new OAuthToken(
                        app.id(),
                        "access",
                        // One active connection holds a token, and its renewal secret identifies it.
                        UUID.randomUUID().toString(),
                        Instant.now().plusSeconds(3600)),
                credentials);
        lifecycle.bindApp(row);
        return row;
    }

    private String route(String key) {
        return routingMac(key, "hephaestus-figma-route-key").substring(0, 16) + "/" + registration;
    }

    @Override
    WebhookSet hooks() {
        var subscription = new WebhookSet.Hook(hook, null, "22", null, selection + "/file:abc123/FILE_UPDATE");
        return new WebhookSet(registration, WebhookSet.Target.SUBSCRIPTION, route(presentKey), List.of(subscription));
    }

    @Override
    String handledEvent() {
        return "FILE_UPDATE";
    }

    @Override
    Map<String, String> unhandledEvents() {
        return Map.of("LIBRARY_PUBLISH", "other");
    }

    @Override
    HttpStatus unknownEventStatus() {
        return HttpStatus.UNAUTHORIZED;
    }

    @Override
    HttpStatus accepted() {
        return HttpStatus.OK;
    }

    @Override
    String presentKey() {
        return presentKey;
    }

    @Override
    String retiredKey() {
        return "test-retired-routing-key-not-real-0123456789";
    }

    @Override
    @Nullable
    String signatureHeader() {
        return null;
    }

    @Override
    String bodyNotSignedBecause() {
        return "Figma returns a passcode in the JSON body.";
    }

    @Override
    Delivery delivery(Connection connection, String event, String id, String key) {
        String path = "figma/" + route(key) + "/" + hook;
        String body = JSON.createObjectNode()
                .put("event_type", event)
                .put("webhook_id", "22")
                .put("file_key", "abc123")
                .put(
                        "timestamp",
                        START.plusNanos(Integer.toUnsignedLong(id.hashCode())).toString())
                .put("file_name", "Private name")
                .put("passcode", routingMac(key, path))
                .toString();
        return new Delivery("/webhooks/" + path, Map.of(), body);
    }

    @Override
    protected String kept(Delivery delivery) {
        var input = JSON.readTree(delivery.body());
        return JSON.createObjectNode()
                .put("event_type", handledEvent())
                .put("webhook_id", "22")
                .put("file_key", "abc123")
                .put("timestamp", input.path("timestamp").asString())
                .put("hook", hook.toString())
                .toString();
    }

    @Override
    Change change(Connection connection) {
        long workspace = connection.getWorkspaceId();
        long owner = connection.getId();
        inWorkspace(workspace, () -> jdbc.update("""
                INSERT INTO figma.selection(workspace_id,connection_id,id,scope,workspace_visible,name,synced_at)
                VALUES (?,?,?,'file:abc123',false,'Checkout',now())
                """, workspace, owner, selection));
        return new Change() {
            @Override
            public Delivery delivery(int version, String id) {
                // A notification identifies a file. Replays always read its current metadata.
                file.version = version;
                return FigmaInboundDeliveryIntegrationTest.this.delivery(connection, handledEvent(), id);
            }

            @Override
            public String expected(int version) {
                return Integer.toString(version);
            }

            @Override
            public @Nullable String stored() {
                return inWorkspace(
                        workspace, () -> jdbc.queryForObject("""
                        SELECT max(version) FROM figma.file WHERE workspace_id=? AND connection_id=? AND selection_id=?
                        """, String.class, workspace, owner, selection));
            }

            @Override
            public void undo() {
                assertThat(inWorkspace(
                                workspace,
                                () -> jdbc.update(
                                        "DELETE FROM figma.file WHERE workspace_id=? AND connection_id=? AND selection_id=?",
                                        workspace,
                                        owner,
                                        selection)))
                        .isOne();
            }
        };
    }

    /** The database gives the rows of Figma only to their workspace. */
    private <T extends @Nullable Object> T inWorkspace(long workspace, Supplier<T> rows) {
        return asCaller(() -> OrganizationJobs.workspace(workspace).call(rows::get));
    }
}
