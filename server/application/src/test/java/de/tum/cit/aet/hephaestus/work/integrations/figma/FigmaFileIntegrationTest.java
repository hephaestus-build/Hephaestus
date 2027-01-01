package de.tum.cit.aet.hephaestus.work.integrations.figma;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.IntegrationApp;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.UnconfirmedAction;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaCatalog.File;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaNotice;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import jakarta.persistence.EntityManager;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webclient.WebClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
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
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private EntityManager entities;

    @Autowired
    private SystemSecrets secrets;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private RecordedFigma figma;

    @Autowired
    private ConnectionClients clients;

    @Autowired
    private FigmaEvents events;

    @Autowired
    private Integration<File, List<File>, FigmaEvent, FigmaFiles.Access> integration;

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordedFigma {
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
                    case "/v1/files/abc123/meta" -> """
                            {"file":{"name":"Checkout","editorType":"figma","version":"41","last_touched_at":"2027-01-01T10:00:00Z"}}
                            """;
                    case "/v1/files/abc123/comments" ->
                        comments(request.method().name());
                    case "/v1/files/abc123/nodes" -> FigmaCourseTest.NODE;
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

    private UUID registration() {
        var app = IntegrationApp.offer(ProviderType.FIGMA, "https://www.figma.com");
        app.setClientId("client");
        app.replaceClientSecret(UUID.randomUUID().toString(), secrets);
        app.setScopes("current_user:read file_metadata:read");
        transactions.executeWithoutResult(status -> entities.persist(app));
        return app.getId();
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

    @Test
    void checkSelectOpenAndWithdrawAFrameThroughWork() {
        var owner = persistUser("testuser");
        var other = persistUser("mentor");
        var workspace = createWorkspace("figma-file", "Figma", "figma-file", AccountType.ORG, owner);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        var app = registration();
        var opening =
                new Connection(workspace.getId(), IntegrationKind.FIGMA, new FigmaConfig(app, "writer", false, null));
        opening.setCredentials(
                new OAuthToken(app, "access", "refresh", Instant.now().plusSeconds(3600)), converter);
        opening.allowActions(Set.of(Integration.Operation.COMMENT, Integration.Operation.REPLY));
        lifecycle.bindApp(opening);
        var connection = ConnectionFixtures.connect(lifecycle, connections.saveAndFlush(opening));
        String setup = "/connections/" + connection.getId() + "/figma";
        String files = "/work/figma/files";
        long admin = accountId(owner);
        long member = accountId(other);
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
                .bodyValue(Map.of("scope", "file:abc123", "workspaceVisible", true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        var directory = get(files + "?name=check", member);
        assertThat(directory.at("/content/0/reference/title").asString()).isEqualTo("Checkout");
        String item = directory.at("/content/0/id").asString();
        String path = files + "/" + item + "?part=frame&member=6:7";
        var frame = get(path, member);
        assertThat(frame.at("/work/revision").asString()).isEqualTo("41");
        assertThat(frame.at("/image/mimeType").asString()).isEqualTo("image/png");
        assertThat(frame.at("/image/data").asString()).isEqualTo(FigmaCourseTest.PNG);
        assertThat(frame.at("/image/sha256").asString()).hasSize(64);
        var reader = reads.bind(workspace.getId(), connection.getId(), 0, Purpose.WORK);
        var link = URI.create("https://www.figma.com/design/abc123/Payment?node-id=6-7");
        var target = reader.resolve(link).orElseThrow();
        var location = get("/work/links/resolve?url=" + link, member);
        assertThat(location.path("itemId").asString()).isEqualTo(item);
        assertThat(location.path("kind").asString()).isEqualTo("figma.file");
        assertThat(location.path("place").asString()).isEqualTo("6:7");
        assertThat(location.path("version").asString()).isEqualTo("41");
        assertThat(target.address().item()).isEqualTo(item);
        assertThat(reader.open(target.address()))
                .isInstanceOfSatisfying(
                        Content.class,
                        content -> assertThat(content.value().parts().getLast().content())
                                .contains("Button"));
        linkedFrameAndDiscussion(
                workspace.getId(),
                connection.getId(),
                link,
                UUID.fromString(selection.path("id").asString()));
        http.delete()
                .uri("/workspaces/figma-file" + setup + "/selections/"
                        + selection.path("id").asString())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .exchange()
                .expectStatus()
                .isNoContent();
        assertThat(reader.match(link)).isEmpty();
        noLink(link, member);
        assertThat(get(files, member).path("content").size()).isZero();
        http.get()
                .uri("/workspaces/figma-file" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    private void linkedFrameAndDiscussion(long workspace, long connection, URI link, UUID selection) {
        var reader = reads.bind(workspace, connection, 0, Purpose.REVIEW);
        var frame = reader.resolve(link).orElseThrow().address();
        var read = new WorkReads.Read(reader, UUID.randomUUID(), WorkReads.Owner.WORK);
        try {
            var images = reads.follow(read, new Follow(frame, "image", false, new Page(0, 10)));
            assertThat(images.items()).hasSize(1);
            var image = images.items().getFirst().address();
            assertThat(image.member()).contains("6:7");
            assertThat(image.version()).contains("41");
            assertThat(reads.open(read, image)).isInstanceOfSatisfying(WorkReads.Opened.class, opened -> {
                assertThat(opened.image().orElseThrow().data())
                        .isEqualTo(Base64.getDecoder().decode(FigmaCourseTest.PNG));
                assertThat(opened.verifies("6:7", "Pay")).isTrue();
            });
        } finally {
            reads.release(workspace, read.owner(), read.cause());
        }
        var receiver = new Receiver(workspace, connection);
        var actions = new ActionDispatcher(integration.actions(), key -> Optional.empty());
        var writes = new ArrayList<String>();
        var client = clients.open(receiver);
        var file = new ActionInput.Address(frame.item(), Optional.empty());
        var comment = new ActionInput.Comment(file, frame.member(), "The button hides the saved card.");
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
                new FigmaNotice(selection, "file:abc123", "FILE_COMMENT", "abc123", Optional.of("101"), Instant.now());
        var delivery = new Event("figma", "file", workspace, notice.at(), "{}", notice, connection);
        var inbound = events.refresh(receiver, delivery, new FigmaEvent(notice, List.of()), EventSteps.untracked())
                .orElseThrow();
        var observed = integration.listen().translate(inbound).getFirst();
        assertThat(observed.address()).isEqualTo(Observation.Address.REPLY_TO_US);
        assertThat(observed.actor()).isEqualTo(Observation.Actor.PERSON);
        assertThat(observed.subject()).contains("author");
        assertThat(observed.item()).isEqualTo(frame.item());
        assertThat(observed.thread()).contains("100");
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
        var app = registration();
        var opening =
                new Connection(workspace.getId(), IntegrationKind.FIGMA, new FigmaConfig(app, "writer", false, null));
        opening.setCredentials(
                new OAuthToken(app, "access", "refresh", Instant.now().plusSeconds(3600)), converter);
        lifecycle.bindApp(opening);
        var connection = ConnectionFixtures.connect(lifecycle, connections.saveAndFlush(opening));
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(member).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(connection.getServerId()));
        identity.setProviderUserKey("reader");
        identities.saveAndFlush(identity);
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
                .is4xxClientError();
        assertThat(get(files, member).path("content").size()).isZero();
        confirm(grant, member);
        var directory = get(files, member);
        assertThat(directory.path("content").size()).isOne();
        String item = directory.at("/content/0/id").asString();
        String path = files + "/" + item + "?part=frame&member=6:7";
        assertThat(get(files, admin).path("content").size()).isZero();
        var link = URI.create("https://www.figma.com/design/abc123/Payment?node-id=6-7");
        noLink(link, admin);
        assertThat(get("/work/links/resolve?url=" + link, member).path("itemId").asString())
                .isEqualTo(item);
        assertThat(reads.bind(workspace.getId(), connection.getId(), 0, Purpose.WORK)
                        .match(link))
                .isEmpty();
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
        transactions.executeWithoutResult(status ->
                jdbc.sql("""
                UPDATE figma.file_access SET expires_at=statement_timestamp()-interval '1 second'
                WHERE workspace_id=? AND connection_id=?
                """).params(workspace.getId(), connection.getId()).update());
        assertThat(get(files, member).path("content").size()).isZero();
        confirm(grant, member);
        http.delete()
                .uri(grant)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + member))
                .exchange()
                .expectStatus()
                .isNoContent();
        assertThat(get(files, member).path("content").size()).isZero();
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
        return Objects.requireNonNull(transactions.execute(status -> jdbc.sql("""
                SELECT expires_at FROM figma.file_access WHERE workspace_id=? AND connection_id=?
                """)
                .params(workspace, connection)
                .query((row, index) -> row.getTimestamp(1).toInstant())
                .single()));
    }
}
