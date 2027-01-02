package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ReadingContract;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.context.evidence.pin.InMemoryEvidenceObjects;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.File;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.Listing;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaNotice;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.RestoreRows;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webclient.WebClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@Import(FigmaFileIntegrationTest.RecordedFigma.class)
class FigmaFileIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private WebTestClient http;

    @Autowired
    private WorkReads reads;

    @Autowired
    private FigmaFileReader cases;

    @Autowired
    private FigmaFileSource source;

    @Autowired
    private RegisteredItemLabels labels;

    @Autowired
    private FigmaFileAuthors authors;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private RecordedFigma figma;

    @Autowired
    private ConnectionClients clients;

    @Autowired
    private FigmaEvents events;

    @Autowired
    private PublicApiUrls urls;

    @Autowired
    private Integration<File, Listing, FigmaEvent, FigmaFileRepository.Access> integration;

    @Autowired
    private FigmaSync refresh;

    @Autowired
    private FigmaSelectionRepository selections;

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordedFigma {
        @Bean
        @Primary
        InMemoryEvidenceObjects evidenceObjects() {
            return new InMemoryEvidenceObjects();
        }

        private final AtomicInteger renewals = new AtomicInteger();
        private final AtomicInteger renewedReads = new AtomicInteger();
        private volatile CountDownLatch refreshing = new CountDownLatch(0);
        private volatile CountDownLatch release = new CountDownLatch(0);
        final AtomicBoolean denied = new AtomicBoolean();
        final AtomicInteger posted = new AtomicInteger();

        private String comments(String method) {
            if (method.equals("POST"))
                return switch (posted.incrementAndGet()) {
                    case 1 -> FigmaCourseTest.ROOT;
                    case 2 ->
                        FigmaCourseTest.QUESTION
                                .replace("101", "102")
                                .replace("author", "writer")
                                .replace("Which button?", "Continue.");
                    default -> throw new AssertionError("Unexpected extra comment");
                };
            assertThat(method).isEqualTo("GET");
            return posted.get() == 0
                    ? "{\"comments\":[]}"
                    : "{\"comments\":[" + FigmaCourseTest.ROOT + "," + FigmaCourseTest.QUESTION + "]}";
        }

        @Bean
        WebClientCustomizer figmaAnswers() {
            return builder -> builder.filter((request, next) -> {
                var uri = request.url();
                if ("figma-alpha-api.s3.us-west-2.amazonaws.com".equals(uri.getHost())) {
                    assertThat(request.headers().containsHeader(HttpHeaders.AUTHORIZATION))
                            .isFalse();
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .body(Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(
                                    Base64.getDecoder().decode(FigmaCourseTest.PNG))))
                            .build());
                }
                if (!"api.figma.com".equals(uri.getHost())) return next.exchange(request);
                if (uri.getPath().equals("/v1/oauth/refresh")) {
                    renewals.incrementAndGet();
                    refreshing.countDown();
                    return Mono.fromCallable(() -> {
                        assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
                        return ClientResponse.create(HttpStatus.OK)
                                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                                .body("""
                                {"token_type":"bearer","access_token":"renewed","expires_in":7776000}
                                """)
                                .build();
                    });
                }
                if (uri.getPath().equals("/v1/files/abc123/meta")
                        && "Bearer renewed".equals(request.headers().getFirst(HttpHeaders.AUTHORIZATION)))
                    renewedReads.incrementAndGet();
                if (uri.getPath().equals("/v1/oauth/token")) {
                    assertThat(request.method().name()).isEqualTo("POST");
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, "application/json")
                            .body("""
                            {"token_type":"bearer","access_token":"member","expires_in":3600,"refresh_token":"again"}
                            """)
                            .build());
                }
                if (uri.getPath().equals("/v1/files/removed/meta"))
                    return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
                boolean personal = "Bearer member".equals(request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                if (personal && denied.get())
                    return Mono.just(ClientResponse.create(HttpStatus.FORBIDDEN).build());
                if (!uri.getPath().equals("/v1/files/abc123/comments"))
                    assertThat(request.method().name()).isEqualTo("GET");
                String body = switch (uri.getPath()) {
                    case "/v1/me" ->
                        personal
                                ? "{\"id\":\"reader\",\"handle\":\"Member\"}"
                                : "{\"id\":\"writer\",\"handle\":\"Writer\"}";
                    case "/v2/folders/12345/files" -> """
                            {"name":"Payments","files":[{"key":"abc123","name":"Checkout"}]}
                            """;
                    case "/v1/files/abc123/meta" -> """
                            {"file":{"name":"Checkout","editorType":"figma","version":"41","last_touched_at":"2027-01-01T10:00:00Z"}}
                            """;
                    case "/v1/files/abc123/comments" ->
                        comments(request.method().name());
                    case "/v1/files/abc123/versions" -> {
                        if (uri.getQuery() == null) yield """
                                {"versions":[{"id":"41","user":{"id":"writer","handle":"Writer"},"created_at":"2027-01-01T10:00:00Z"}],
                                "pagination":{"next_page":"https://api.figma.com/v1/files/abc123/versions?before=41"}}
                                """;
                        assertThat(uri.getQuery()).isEqualTo("before=41");
                        yield """
                                {"versions":[{"id":"40","user":{"id":"writer","handle":"Writer"},"created_at":"2026-12-31T10:00:00Z"}]}
                                """;
                    }
                    case "/v1/files/abc123" -> """
                        {"version":"41","document":{"type":"DOCUMENT","id":"0:0","children":[
                          {"id":"1:2","type":"CANVAS","name":"Checkout","children":[{"type":"FRAME","name":"Pay","id":"6:7"}]}]}}
                        """;
                    case "/v1/files/abc123/nodes" -> uri.getQuery().contains("ids=1:2") ? """
                            {"version":"41","nodes":{"1:2":{"document":{"id":"1:2","type":"CANVAS","name":"Checkout",
                            "children":[{"id":"6:7","type":"FRAME","name":"Pay"}]},"components":{}}}}
                            """ : FigmaCourseTest.NODE;
                    case "/v1/images/abc123" -> FigmaCourseTest.IMAGE;
                    default -> throw new AssertionError("Unexpected Figma request to " + uri.getPath());
                };
                return Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, "application/json")
                        .body(body)
                        .build());
            });
        }
    }

    private UUID registration(long admin) {
        var app = Objects.requireNonNull(http.post()
                .uri("/workspaces/figma-file/integration-apps")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .bodyValue(Map.of(
                        "kind", "FIGMA",
                        "serverUrl", "https://www.figma.com",
                        "clientId", "client",
                        "clientSecret", UUID.randomUUID().toString()))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        assertThat(app.has("clientSecret")).isFalse();
        return UUID.fromString(app.path("id").asString());
    }

    private JsonNode get(String path, long account) {
        return Objects.requireNonNull(http.get()
                .uri("/workspaces/figma-file" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void checkAndFirstSyncShareOneRenewalAndNeverReviveADisconnectedGrant(boolean disconnect) throws Exception {
        var owner = persistUser("testuser");
        long workspace = createWorkspace("figma-file", "Figma", "figma-file", AccountType.ORG, owner)
                .getId();
        long admin = accountId(owner);
        var app = registration(admin);
        var opening = new Connection(workspace, IntegrationKind.FIGMA, new FigmaConfig(app, "writer", false, null));
        opening.setCredentials(
                new OAuthToken(
                        app,
                        "expired",
                        UUID.randomUUID().toString(),
                        Instant.now().minusSeconds(60)),
                converter);
        var organization = fixtureSql.first();
        organization.bind().run(() -> lifecycle.bindApp(opening));
        // Simulate restart after expiry without publishing an activation event before the two callers start.
        ConnectionFixtures.reachState(opening, ConnectionState.ACTIVE);
        var connection = fixtureSql.read(jdbc -> connections.saveAndFlush(opening));
        var receiver = new Receiver(workspace, connection.getId());
        fixtureSql.write(jdbc -> PublicAddressRows.belongTo(jdbc, urls));
        OrganizationJobs.workspace(workspace)
                .run(() ->
                        fixtureSql.write(jdbc -> jdbc.update("""
                INSERT INTO figma.selection(workspace_id,connection_id,id,scope,workspace_visible,name,synced_at)
                VALUES (?,?,?,'file:abc123',true,'Old name',now() - interval '1 day')
                """, workspace, connection.getId(), UUID.randomUUID())));
        RestoreRows.turnOff(fixtureSql);
        figma.renewals.set(0);
        figma.renewedReads.set(0);
        figma.refreshing = new CountDownLatch(1);
        figma.release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var check = executor.submit(() -> http.get()
                    .uri("/workspaces/figma-file/connections/" + connection.getId() + "/figma/check?scope=file:abc123")
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                    .exchange());
            try {
                assertThat(figma.refreshing.await(10, TimeUnit.SECONDS)).isTrue();
                var started = new CountDownLatch(1);
                var sync = executor.submit(() -> organization
                        .bind()
                        .call(() -> OrganizationJobs.workspace(workspace).call(() -> {
                            started.countDown();
                            try {
                                var run = clients.<File, Listing>sync(
                                        receiver,
                                        SyncRun.Pass.FULL,
                                        mock(),
                                        family -> integration.sync().coverage(receiver, family));
                                integration.sync().sync(run);
                                return true;
                            } catch (SecurityException refused) {
                                return false;
                            }
                        })));
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                if (disconnect)
                    organization
                            .bind()
                            .run(() -> OrganizationJobs.workspace(workspace)
                                    .run(() -> ConnectionFixtures.end(lifecycle, connection)));
                figma.release.countDown();
                var response = check.get(20, TimeUnit.SECONDS);
                if (disconnect) response.expectStatus().isForbidden();
                else
                    response.expectStatus()
                            .isOk()
                            .expectBody()
                            .jsonPath("$.name")
                            .isEqualTo("Checkout");
                assertThat(sync.get(20, TimeUnit.SECONDS)).isEqualTo(!disconnect);
            } finally {
                figma.release.countDown();
            }
        }
        assertThat(figma.renewals.get()).isOne();
        assertThat(figma.renewedReads.get()).isEqualTo(disconnect ? 0 : 2);
        var current = fixtureSql.read(jdbc -> connections
                .findByIdAndWorkspaceId(connection.getId(), workspace)
                .orElseThrow());
        assertThat(current.getState()).isEqualTo(disconnect ? ConnectionState.DISCONNECTED : ConnectionState.ACTIVE);
        if (!disconnect) {
            assertThat(current.getCredentialsGeneration()).isEqualTo(connection.getCredentialsGeneration() + 1);
            organization
                    .bind()
                    .run(() -> OrganizationJobs.workspace(workspace).run(() -> {
                        var synced = refresh.list(workspace, connection.getId()).getFirst();
                        assertThat(synced.selection().name()).isEqualTo("Checkout");
                        assertThat(synced.files()).isOne();
                        assertThat(synced.syncedAt()).isAfter(Instant.now().minusSeconds(300));
                        fixtureSql.write(jdbc ->
                                selections.synced(receiver, synced.selection().id(), Optional.empty()));
                        assertThat(refresh.list(workspace, connection.getId())
                                        .getFirst()
                                        .selection()
                                        .name())
                                .isEqualTo("Checkout");
                    }));
        }
    }

    @Test
    void checkSelectOpenAndWithdrawAFrameThroughWork() {
        var owner = persistUser("testuser");
        var other = persistUser("mentor");
        var workspace = createWorkspace("figma-file", "Figma", "figma-file", AccountType.ORG, owner);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        long admin = accountId(owner);
        long member = accountId(other);
        var app = registration(admin);
        var opening =
                new Connection(workspace.getId(), IntegrationKind.FIGMA, new FigmaConfig(app, "writer", true, null));
        opening.setCredentials(
                new OAuthToken(app, "access", "refresh", Instant.now().plusSeconds(3600)), converter);
        fixtureSql.first().bind().run(() -> lifecycle.bindApp(opening));
        var connection = fixtureSql
                .first()
                .bind()
                .call(() -> ConnectionFixtures.connect(lifecycle, connections.saveAndFlush(opening)));
        String setup = "/connections/" + connection.getId() + "/figma";
        String files = "/work/figma/files";
        assertThat(get(setup + "/check?scope=file:abc123", admin).path("name").asString())
                .isEqualTo("Checkout");
        http.get()
                .uri("/workspaces/figma-file" + setup + "/check?scope=file:removed")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .exchange()
                .expectStatus()
                .isEqualTo(422);
        assertThat(get(setup + "/selections", admin).size()).isZero();
        assertThat(get(files, member).path("content").size()).isZero();
        var selection = Objects.requireNonNull(http.post()
                .uri("/workspaces/figma-file" + setup + "/selections")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .bodyValue(Map.of("scope", "folder:12345", "workspaceVisible", true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        assertThat(selection.path("name").asString()).isEqualTo("Payments");
        assertThat(selection.path("files").asInt()).isOne();
        var listed = get(setup + "/selections", admin);
        assertThat(listed.size()).isOne();
        assertThat(listed.path(0)).isEqualTo(selection);
        String sync = "/connections/" + connection.getId() + "/sync";
        var resource = get(sync + "/resources", admin).path(0);
        assertThat(resource.path("id").asString())
                .isEqualTo(selection.path("id").asString());
        assertThat(resource.path("type").asString()).isEqualTo("FOLDER");
        assertThat(resource.at("/reference/title").asString()).isEqualTo("Payments");
        assertThat(resource.path("itemCount").asInt()).isOne();
        assertThat(resource.hasNonNull("lastSyncedAt")).isTrue();
        var status = get(sync, admin);
        assertThat(status.at("/resourceCounts/total").asInt()).isOne();
        assertThat(status.hasNonNull("nextScheduledSyncAt")).isTrue();
        var directory = get(files + "?name=check", member);
        assertThat(directory.at("/content/0/reference/title").asString()).isEqualTo("Checkout");
        String item = directory.at("/content/0/id").asString();
        String path = files + "/" + item + "?partType=node&partKey=6:7";
        var frame = get(path, member);
        assertThat(frame.at("/work/revision").asString()).isEqualTo("41");
        assertThat(frame.at("/image/mimeType").asString()).isEqualTo("image/png");
        assertThat(frame.at("/image/data").asString()).isEqualTo(FigmaCourseTest.PNG);
        assertThat(frame.at("/image/sha256").asString()).hasSize(64);
        // The saved versions are not asked for with a node, and the answer says so by their absence.
        assertThat(frame.hasNonNull("versions")).isFalse();
        var saved = get(files + "/" + item + "?versions=true", member);
        assertThat(saved.at("/versions/0/id").asString()).isEqualTo("41");
        assertThat(saved.at("/versions/1/id").asString()).isEqualTo("40");
        assertThat(saved.path("versions").size()).isEqualTo(2);
        assertThat(saved.hasNonNull("gap")).isFalse();
        checkPersonalAndCase(workspace.getId(), connection, item, admin, member);
        var link = URI.create("https://www.figma.com/design/abc123/Payment?node-id=6-7");

        var location = get("/work/links/resolve?url=" + link, member);
        assertThat(location.path("itemId").asString()).isEqualTo(item);
        assertThat(location.path("kind").asString()).isEqualTo("figma.file");
        assertThat(location.path("partType").asString()).isEqualTo("node");
        assertThat(location.path("partKey").asString()).isEqualTo("6:7");
        assertThat(location.path("version").asString()).isEqualTo("41");
        fixtureSql
                .first()
                .bind()
                .run(() -> OrganizationJobs.workspace(workspace.getId()).run(() -> {
                    var reader = reads.bind(workspace.getId(), connection.getId(), 0, Purpose.WORK);
                    var names = reader.find(new Find(FigmaSync.KIND, "checkout", new Page(0, 10)));
                    assertThat(names.items())
                            .extracting(address -> address.item())
                            .containsExactly(item);
                    assertThat(names.gap()).contains(Gap.INCOMPLETE);
                    // Each part type of the file answers as the one reading contract says.
                    ReadingContract.item(reader, names.items().getFirst());
                    var folder = reader.find(new Find(FigmaSync.KIND, "12345", new Page(0, 10)));
                    assertThat(folder.items()).isEqualTo(names.items());
                    assertThat(reader.find(new Find(FigmaSync.KIND, "folder:12345", new Page(0, 10)))
                                    .items())
                            .isEqualTo(names.items());
                    var text = reader.find(new Find(FigmaSync.KIND, "Pay", new Page(0, 10)));
                    assertThat(text.items()).isEmpty();
                    assertThat(text.gap()).contains(Gap.INCOMPLETE);
                    var target = reader.resolve(link).orElseThrow();
                    assertThat(target.item()).isEqualTo(item);
                    assertThat(reader.open(target))
                            .isInstanceOfSatisfying(
                                    Content.class,
                                    content -> assertThat(content.value()
                                                    .parts()
                                                    .getLast()
                                                    .fields())
                                            .containsEntry("componentName", "Button"));
                    linkedFrameAndDiscussion(
                            workspace.getId(),
                            connection.getId(),
                            link,
                            UUID.fromString(selection.path("id").asString()));
                }));
        http.delete()
                .uri("/workspaces/figma-file" + setup + "/selections/"
                        + selection.path("id").asString())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .exchange()
                .expectStatus()
                .isNoContent();
        assertHiddenFromSharedReader(workspace.getId(), connection.getId(), link);
        noLink(link, member);
        assertThat(get(files, member).path("content").size()).isZero();
        http.get()
                .uri("/workspaces/figma-file" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    private void linkReader(Connection connection, long member) {
        fixtureSql.write(jdbc -> {
            var identity = new Identity();
            identity.setAccount(accountRepository.findById(member).orElseThrow());
            identity.setServerId(Objects.requireNonNull(connection.getServerId()));
            identity.setProviderUserKey("reader");
            identities.saveAndFlush(identity);
        });
    }

    private void allowQuestions(long workspace, long admin, long member) {
        fixtureSql.write(jdbc -> {
            jdbc.update("UPDATE workspace SET practices_enabled=true WHERE id=?", workspace);
            jdbc.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id IN (?,?)", admin, member);
        });
    }

    private void checkPersonalAndCase(long workspace, Connection connection, String item, long admin, long member) {
        linkReader(connection, member);
        allowQuestions(workspace, admin, member);
        var ref = new ItemRef(workspace, Long.parseLong(item), FigmaFileDescriptor.FILE, connection.getId());
        OrganizationJobs.workspace(workspace)
                .run(() -> fixtureSql.write(jdbc -> jdbc.update("""
            UPDATE figma.file SET version_author_subject='reader'
            WHERE workspace_id=? AND connection_id=? AND item_id=?
            """, workspace, connection.getId(), ref.itemId())));
        fixtureSql
                .first()
                .bind()
                .run(() -> OrganizationJobs.workspace(workspace).run(() -> {
                    var other = new ItemRef(workspace, ref.itemId(), ref.kind(), connection.getId() + 1);
                    var unbound = new ItemRef(workspace, ref.itemId(), ref.kind(), null);
                    assertThat(authors.selectedSources(workspace, List.of(ref, other, unbound)))
                            .containsExactlyEntriesOf(Map.of(ref, ref.itemId()));
                    assertThat(authors.identitiesForSource(workspace, FigmaSync.KIND, ref.itemId()))
                            .containsExactly(new PersonIdentity(
                                    Objects.requireNonNull(connection.getServerId()), "reader", null));
                    assertThat(authors.sourcesOfErasedAuthors(workspace, FigmaSync.KIND, List.of(ref.itemId())))
                            .isEmpty();
                    var snapshot = source.pin(ref, null);
                    assertThat(cases.authorize(
                                    new SourceOperations.Access(workspace, member, "case", "case1", 1, "OPERATIONAL"),
                                    ref,
                                    "41"))
                            .isEmpty();
                    for (var access : List.of(
                            new SourceOperations.Access(workspace, admin, "case", "case1", 1, "OPERATIONAL"),
                            new SourceOperations.Access(workspace, member, "run", "chat1", 1, "PERSONAL"))) {
                        assertThat(cases.authorize(access, ref, "40")).isEmpty();
                        assertThat(cases.authorize(access, ref, "41")).isPresent();
                        assertThat(cases.read(access, snapshot))
                                .singleElement()
                                .satisfies(section -> assertThat(
                                                section.entries().getFirst().text())
                                        .contains("FRAME Pay"));
                    }
                }));
    }

    private void linkedFrameAndDiscussion(long workspace, long connection, URI link, UUID selection) {
        var reader = reads.bind(workspace, connection, 0, Purpose.REVIEW);
        var frame = reader.resolve(link).orElseThrow();
        var node = new PartRef(PartType.NODE, "6:7");
        assertThat(frame.part()).contains(node);
        assertThat(frame.version()).contains("41");
        var read = new WorkReads.Read(reader, UUID.randomUUID(), WorkReads.Owner.WORK);
        try {
            assertThat(reads.picture(read, frame)).isInstanceOfSatisfying(WorkReads.Opened.class, opened -> {
                assertThat(opened.reference().form()).isEqualTo(WorkReads.Form.PICTURE);
                assertThat(opened.image().orElseThrow().data())
                        .isEqualTo(Base64.getDecoder().decode(FigmaCourseTest.PNG));
                assertThat(opened.verifies(node, "Pay")).isTrue();
            });
        } finally {
            reads.release(workspace, read.owner(), read.cause());
        }
        var receiver = new Receiver(workspace, connection);
        var actions = new ActionDispatcher(integration.actions(), key -> Optional.empty());
        var writes = new ArrayList<String>();
        var client = clients.open(receiver);
        var file = new ActionInput.Address(frame.item(), Optional.empty());
        var comment = new ActionInput.Comment(file, frame.partKey(), "The button hides the saved card.");
        var state = integration.current(client, frame.item(), file.thread()).orElseThrow();
        var pin = new UnconfirmedAction<>(
                client.principal(),
                "comment",
                "comment",
                "marker",
                actions.declaration("comment").target(comment, state));
        assertThat(actions.perform(pin, client, writes::add))
                .isEqualTo(new ActionHandler.Performed(List.of(new ActionHandler.Location("100", "6:7"))));
        var notice =
                new FigmaNotice(selection, "folder:12345", "FILE_COMMENT", "abc123", Optional.of("101"), Instant.now());
        var delivery = new Event("figma", "file", workspace, notice.at(), "{}", notice, connection);
        var inbound = events.refresh(receiver, delivery, new FigmaEvent(notice, List.of()), EventSteps.untracked())
                .orElseThrow();
        var observed = integration.listen().translate(inbound).getFirst();
        assertThat(observed.address()).isEqualTo(Observation.Address.REPLY_TO_US);
        assertThat(observed.actor()).isEqualTo(Observation.Actor.PERSON);
        assertThat(observed.subject()).contains("author");
        assertThat(observed.item()).isEqualTo(frame.item());
        assertThat(observed.thread()).contains("100");
        var question = observed.messageAddress().orElseThrow();
        assertThat(question.part()).contains(new PartRef(PartType.COMMENT, "101"));
        assertThat(reader.open(question))
                .isInstanceOfSatisfying(
                        Content.class,
                        answer -> assertThat(answer.value().parts().getFirst().content())
                                .contains("Which button?"));
        var thread = new ActionInput.Address(frame.item(), observed.thread());
        var reply = new ActionInput.Reply(thread, "Continue.");
        var current = integration.current(client, frame.item(), thread.thread()).orElseThrow();
        var answer = new UnconfirmedAction<>(
                client.principal(),
                "reply",
                "answer",
                "marker",
                actions.declaration("reply").target(reply, current));
        assertThat(actions.perform(answer, client, writes::add))
                .isEqualTo(new ActionHandler.Performed(List.of(new ActionHandler.Location("102", "100"))));
        assertThat(writes).containsExactly("figma.comment", "figma.reply");
        assertThat(figma.posted.get()).isEqualTo(2);
    }

    @Test
    void restrictedFilesRequirePersonalConfirmationAndNeverEnterSharedReviews() {
        var owner = persistUser("testuser");
        var other = persistUser("mentor");
        var workspace = createWorkspace("figma-file", "Figma", "figma-file", AccountType.ORG, owner);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        long admin = accountId(owner);
        long member = accountId(other);
        var app = registration(admin);
        var opening =
                new Connection(workspace.getId(), IntegrationKind.FIGMA, new FigmaConfig(app, "writer", false, null));
        opening.setCredentials(
                new OAuthToken(app, "access", "refresh", Instant.now().plusSeconds(3600)), converter);
        fixtureSql.first().bind().run(() -> lifecycle.bindApp(opening));
        var connection = fixtureSql
                .first()
                .bind()
                .call(() -> ConnectionFixtures.connect(lifecycle, connections.saveAndFlush(opening)));
        linkReader(connection, member);
        String setup = "/workspaces/figma-file/connections/" + connection.getId() + "/figma";
        String files = "/work/figma/files";
        http.post()
                .uri(setup + "/selections")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .bodyValue(Map.of("scope", "file:abc123", "workspaceVisible", false))
                .exchange()
                .expectStatus()
                .isOk();
        assertThat(get(files, member).path("content").size()).isZero();
        String grant = setup + "/access";
        var start = Objects.requireNonNull(http.post()
                .uri(grant)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        String state = Objects.requireNonNull(
                UriComponentsBuilder.fromUriString(start.path("url").asString())
                        .build()
                        .getQueryParams()
                        .getFirst("state"));
        http.post()
                .uri(grant + "/return")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member))
                .bodyValue(Map.of("code", "approved", "state", state))
                .exchange()
                .expectStatus()
                .isNoContent();
        http.post()
                .uri(grant + "/return")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member))
                .bodyValue(Map.of("code", "approved", "state", state))
                .exchange()
                .expectStatus()
                .isBadRequest();
        assertThat(get(files, member).path("content").size()).isZero();
        confirm(grant, member);
        var directory = get(files, member);
        assertThat(directory.path("content").size()).isOne();
        String item = directory.at("/content/0/id").asString();
        String path = files + "/" + item + "?partType=node&partKey=6:7";
        assertThat(get(files, admin).path("content").size()).isZero();
        assertThat(get(files + "?name=checkout", admin).path("content").size()).isZero();
        assertThat(get(files + "?name=checkout", member).path("content").size()).isOne();
        allowQuestions(workspace.getId(), admin, member);
        var ref = new ItemRef(workspace.getId(), Long.parseLong(item), FigmaFileDescriptor.FILE, connection.getId());
        personalSearch(ref, member, true);
        personalSearch(ref, admin, false);
        var link = URI.create("https://www.figma.com/design/abc123/Payment?node-id=6-7");
        noLink(link, admin);
        assertThat(get("/work/links/resolve?url=" + link, member).path("itemId").asString())
                .isEqualTo(item);
        assertHiddenFromSharedReader(workspace.getId(), connection.getId(), link);
        Instant before = expiry(workspace.getId(), connection.getId());
        assertThat(get(path, member).at("/work/revision").asString()).isEqualTo("41");
        assertThat(expiry(workspace.getId(), connection.getId())).isEqualTo(before);
        figma.denied.set(true);
        try {
            http.get()
                    .uri("/workspaces/figma-file" + path)
                    .headers(h -> h.setBearerAuth("mock-jwt-member-" + member))
                    .exchange()
                    .expectStatus()
                    .isNotFound();
        } finally {
            figma.denied.set(false);
        }
        assertThat(get(files, member).path("content").size()).isZero();
        confirm(grant, member);
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> fixtureSql.write(jdbc -> jdbc.update("""
                UPDATE figma.file_access SET expires_at=statement_timestamp()-interval '1 second'
                WHERE workspace_id=? AND connection_id=?
                """, workspace.getId(), connection.getId())));
        assertThat(get(files, member).path("content").size()).isZero();
        confirm(grant, member);
        http.delete()
                .uri(grant)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + member))
                .exchange()
                .expectStatus()
                .isNoContent();
        assertThat(get(files, member).path("content").size()).isZero();
        personalSearch(ref, member, false);
    }

    private void personalSearch(ItemRef file, long account, boolean confirmed) {
        long workspace = file.workspaceId();
        fixtureSql
                .first()
                .bind()
                .run(() -> OrganizationJobs.workspace(workspace).run(() -> {
                    var reader = reads.bind(
                            workspace, Objects.requireNonNull(file.connectionId()), account, Purpose.PERSONAL);
                    var matches = reader.find(new Find(FigmaSync.KIND, "checkout", new Page(0, 10)));
                    assertThat(labels.modelLabels(workspace, List.of(file))).isEmpty();
                    var visible = labels.modelLabels(reader, List.of(file));
                    if (confirmed) {
                        assertThat(matches.items())
                                .extracting(address -> address.item())
                                .containsExactly(Long.toString(file.itemId()));
                        assertThat(visible).containsOnlyKeys(file.itemId());
                        var label = Objects.requireNonNull(visible.get(file.itemId()));
                        assertThat(label.title()).isEqualTo("Checkout");
                        assertThat(label.url()).isEqualTo("https://www.figma.com/design/abc123/Design?version-id=41");
                    } else {
                        assertThat(matches.items()).isEmpty();
                        assertThat(visible).isEmpty();
                    }
                }));
    }

    private void assertHiddenFromSharedReader(long workspace, long connection, URI link) {
        fixtureSql
                .first()
                .bind()
                .run(() -> OrganizationJobs.workspace(workspace).run(() -> {
                    var shared = reads.bind(workspace, connection, 0, Purpose.WORK);
                    assertThat(shared.match(link)).isEmpty();
                    assertThat(shared.find(new Find(FigmaSync.KIND, "checkout", new Page(0, 10)))
                                    .items())
                            .isEmpty();
                }));
    }

    private void noLink(URI link, long member) {
        http.get()
                .uri("/workspaces/figma-file/work/links/resolve?url=" + link)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + member))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    private void confirm(String grant, long member) {
        http.post()
                .uri(grant + "/files")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member))
                .bodyValue(Map.of("fileKey", "abc123"))
                .exchange()
                .expectStatus()
                .isNoContent();
    }

    private Instant expiry(long workspace, long connection) {
        return OrganizationJobs.workspace(workspace)
                .call(() -> fixtureSql.read(jdbc -> Objects.requireNonNull(jdbc.queryForObject(
                        """
                SELECT expires_at FROM figma.file_access WHERE workspace_id=? AND connection_id=?
                """, (row, index) -> row.getTimestamp(1).toInstant(), workspace, connection))));
    }
}
