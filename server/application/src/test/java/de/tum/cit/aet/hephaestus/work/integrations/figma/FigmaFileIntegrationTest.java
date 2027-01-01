package de.tum.cit.aet.hephaestus.work.integrations.figma;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.IntegrationApp;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import java.util.concurrent.atomic.AtomicBoolean;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.net.URI;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webclient.WebClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@Import(FigmaFileIntegrationTest.RecordedFigma.class)
class FigmaFileIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired private ConnectionRepository connections;
    @Autowired private ConnectionLifecycle lifecycle;
    @Autowired private CredentialBundleConverter converter;
    @Autowired private WebTestClient http;
    @Autowired private WorkReads reads;

    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcClient jdbc;
    @Autowired private EntityManager entities;
    @Autowired private SystemSecrets secrets;
    @Autowired private IdentityRepository identities;
    @Autowired private RecordedFigma figma;

    @TestConfiguration(proxyBeanMethods=false)
    static class RecordedFigma {
        final AtomicBoolean denied = new AtomicBoolean();

        @Bean WebClientCustomizer figmaAnswers() {
            return builder -> builder.filter((request,next) -> {
                var uri = request.url();
                if ("figma-alpha-api.s3.us-west-2.amazonaws.com".equals(uri.getHost())) {
                    assertThat(request.headers().containsHeader(HttpHeaders.AUTHORIZATION)).isFalse();
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .body(Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(
                                    Base64.getDecoder().decode(FigmaCourseTest.PNG)))).build());
                }
                if (!"api.figma.com".equals(uri.getHost())) return next.exchange(request);
                if (uri.getPath().equals("/v1/oauth/token")) {
                    assertThat(request.method().name()).isEqualTo("POST");
                    return Mono.just(ClientResponse.create(HttpStatus.OK).header(HttpHeaders.CONTENT_TYPE,"application/json").body("""
                            {"token_type":"bearer","access_token":"member","expires_in":3600,"refresh_token":"again"}
                            """).build());
                }
                boolean personal = "Bearer member".equals(request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                if (personal && denied.get()) return Mono.just(ClientResponse.create(HttpStatus.FORBIDDEN).build());
                assertThat(request.method().name()).isEqualTo("GET");
                String body = switch (uri.getPath()) {
                    case "/v1/me" -> personal ? "{\"id\":\"reader\",\"handle\":\"Member\"}" : "{\"id\":\"writer\",\"handle\":\"Writer\"}";
                    case "/v1/files/abc123/meta" -> """
                            {"file":{"name":"Checkout","editorType":"figma","version":"41","last_touched_at":"2027-01-01T10:00:00Z"}}
                            """;
                    case "/v1/files/abc123/nodes" -> FigmaCourseTest.NODE;
                    case "/v1/images/abc123" -> FigmaCourseTest.IMAGE;
                    default -> throw new AssertionError("Unexpected Figma request to "+uri.getPath());
                };
                return Mono.just(ClientResponse.create(HttpStatus.OK).header(HttpHeaders.CONTENT_TYPE,"application/json").body(body).build());
            });
        }
    }

    private JsonNode get(String path,long account) {
        return Objects.requireNonNull(http.get().uri("/workspaces/figma-file"+path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-"+account))
                .exchange().expectStatus().isOk().expectBody(JsonNode.class).returnResult().getResponseBody());
    }

    @Test void checkSelectOpenAndWithdrawAFrameThroughWork() {
        var owner = persistUser("testuser");
        var other = persistUser("mentor");
        var workspace = createWorkspace("figma-file","Figma","figma-file",AccountType.ORG,owner);
        ensureMembership(workspace,other,Membership.WorkspaceRole.MEMBER);
        var app = UUID.randomUUID();
        var opening = new Connection(workspace.getId(),IntegrationKind.FIGMA,new FigmaConfig(app,"writer",false,null));
        opening.setCredentials(new OAuthToken(app,"access","refresh",Instant.now().plusSeconds(3600)),converter);
        var connection = ConnectionFixtures.connect(lifecycle,connections.saveAndFlush(opening));
        String setup = "/connections/"+connection.getId()+"/figma";
        String files = "/work/figma/files";
        long admin = accountId(owner);
        long member = accountId(other);
        assertThat(get(setup+"/check?scope=file:abc123",admin).path("name").asString()).isEqualTo("Checkout");
        assertThat(get(setup+"/selections",admin).size()).isZero();
        assertThat(get(files,member).path("files").size()).isZero();
        var selection = Objects.requireNonNull(http.post().uri("/workspaces/figma-file"+setup+"/selections")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-"+admin))
                .bodyValue(Map.of("scope","file:abc123","workspaceVisible",true))
                .exchange().expectStatus().isOk().expectBody(JsonNode.class).returnResult().getResponseBody());
        var directory = get(files+"?name=check",member);
        assertThat(directory.at("/files/0/reference/title").asString()).isEqualTo("Checkout");
        String item = directory.at("/files/0/id").asString();
        String path = files+"/"+item+"?part=frame&member=6:7";
        var frame = get(path,member);
        assertThat(frame.at("/work/revision").asString()).isEqualTo("41");
        assertThat(frame.at("/image/mimeType").asString()).isEqualTo("image/png");
        assertThat(frame.at("/image/data").asString()).isEqualTo(FigmaCourseTest.PNG);
        assertThat(frame.at("/image/sha256").asString()).hasSize(64);
        var reader = reads.bind(workspace.getId(),connection.getId(),0,Purpose.WORK);
        var link = URI.create("https://www.figma.com/design/abc123/Payment?node-id=6-7");
        var target = reader.resolve(link).orElseThrow();
        assertThat(target.address().item()).isEqualTo(item);
        assertThat(reader.open(target.address())).isInstanceOfSatisfying(Content.class,content ->
                assertThat(content.value().parts().getLast().content()).contains("Button"));
        http.delete().uri("/workspaces/figma-file"+setup+"/selections/"+selection.path("id").asString())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-"+admin))
                .exchange().expectStatus().isNoContent();
        assertThat(reader.match(link)).isEmpty();
        assertThat(get(files,member).path("files").size()).isZero();
        http.get().uri("/workspaces/figma-file"+path).headers(headers -> headers.setBearerAuth("mock-jwt-member-"+member))
                .exchange().expectStatus().isNotFound();
    }

    @Test void restrictedFilesRequirePersonalConfirmationAndNeverEnterSharedReviews() {
        var owner = persistUser("testuser");
        var other = persistUser("mentor");
        var workspace = createWorkspace("figma-file","Figma","figma-file",AccountType.ORG,owner);
        ensureMembership(workspace,other,Membership.WorkspaceRole.MEMBER);
        long admin = accountId(owner);
        long member = accountId(other);
        var app = IntegrationApp.offer(ProviderType.FIGMA,"https://www.figma.com");
        app.setClientId("client");
        app.replaceClientSecret(UUID.randomUUID().toString(),secrets);
        app.setScopes("current_user:read file_metadata:read");
        transactions.executeWithoutResult(status -> entities.persist(app));
        var opening = new Connection(workspace.getId(),IntegrationKind.FIGMA,new FigmaConfig(app.getId(),"writer",false,null));
        opening.setCredentials(new OAuthToken(app.getId(),"access","refresh",Instant.now().plusSeconds(3600)),converter);
        var connection = ConnectionFixtures.connect(lifecycle,connections.saveAndFlush(opening));
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(member).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(connection.getServerId()));
        identity.setProviderUserKey("reader");
        identities.saveAndFlush(identity);
        String setup = "/workspaces/figma-file/connections/"+connection.getId()+"/figma";
        String files = "/work/figma/files";
        http.post().uri(setup+"/selections")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-"+admin))
                .bodyValue(Map.of("scope","file:abc123","workspaceVisible",false)).exchange().expectStatus().isOk();
        assertThat(get(files,member).path("files").size()).isZero();
        String grant = setup+"/access";
        var start = Objects.requireNonNull(http.post().uri(grant)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-"+member))
                .exchange().expectStatus().isOk().expectBody(JsonNode.class).returnResult().getResponseBody());
        String state = Objects.requireNonNull(UriComponentsBuilder.fromUriString(start.path("url").asString())
                .build().getQueryParams().getFirst("state"));
        http.post().uri(grant+"/return").headers(headers -> headers.setBearerAuth("mock-jwt-member-"+member))
                .bodyValue(Map.of("code","approved","state",state)).exchange().expectStatus().isNoContent();
        http.post().uri(grant+"/return").headers(headers -> headers.setBearerAuth("mock-jwt-member-"+member))
                .bodyValue(Map.of("code","approved","state",state)).exchange().expectStatus().is4xxClientError();
        assertThat(get(files,member).path("files").size()).isZero();
        confirm(grant,member);
        var directory = get(files,member);
        assertThat(directory.path("files").size()).isOne();
        String item = directory.at("/files/0/id").asString();
        String path = files+"/"+item+"?part=frame&member=6:7";
        assertThat(get(files,admin).path("files").size()).isZero();
        var link = URI.create("https://www.figma.com/design/abc123/Payment?node-id=6-7");
        assertThat(reads.bind(workspace.getId(),connection.getId(),0,Purpose.WORK).match(link)).isEmpty();
        Instant before = expiry(workspace.getId(),connection.getId());
        assertThat(get(path,member).at("/work/revision").asString()).isEqualTo("41");
        assertThat(expiry(workspace.getId(),connection.getId())).isEqualTo(before);
        figma.denied.set(true);
        try {
            http.get().uri("/workspaces/figma-file"+path).headers(h -> h.setBearerAuth("mock-jwt-member-"+member))
                    .exchange().expectStatus().isNotFound();
        } finally {
            figma.denied.set(false);
        }
        assertThat(get(files,member).path("files").size()).isZero();
        confirm(grant,member);
        transactions.executeWithoutResult(status -> jdbc.sql("""
                UPDATE figma.file_access SET expires_at=statement_timestamp()-interval '1 second'
                WHERE workspace_id=? AND connection_id=?
                """).params(workspace.getId(),connection.getId()).update());
        assertThat(get(files,member).path("files").size()).isZero();
        confirm(grant,member);
        http.delete().uri(grant).headers(h -> h.setBearerAuth("mock-jwt-member-"+member))
                .exchange().expectStatus().isNoContent();
        assertThat(get(files,member).path("files").size()).isZero();
    }

    private void confirm(String grant,long member) {
        http.post().uri(grant+"/files").headers(headers -> headers.setBearerAuth("mock-jwt-member-"+member))
                .bodyValue(Map.of("fileKey","abc123")).exchange().expectStatus().isNoContent();
    }

    private Instant expiry(long workspace,long connection) {
        return Objects.requireNonNull(transactions.execute(status -> jdbc.sql("""
                SELECT expires_at FROM figma.file_access WHERE workspace_id=? AND connection_id=?
                """).params(workspace,connection).query((row,index) -> row.getTimestamp(1).toInstant()).single()));
    }
}
