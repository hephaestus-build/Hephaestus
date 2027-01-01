package de.tum.cit.aet.hephaestus.work.integrations.figma;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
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

    @TestConfiguration(proxyBeanMethods=false)
    static class RecordedFigma {
        @Bean WebClientCustomizer figmaAnswers() {
            return builder -> builder.filter((request,next) -> {
                var uri = request.url();
                if ("images.example".equals(uri.getHost())) {
                    assertThat(request.headers().containsHeader(HttpHeaders.AUTHORIZATION)).isFalse();
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .body(Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(
                                    Base64.getDecoder().decode(FigmaCourseTest.PNG)))).build());
                }
                if (!"api.figma.com".equals(uri.getHost())) return next.exchange(request);
                assertThat(request.method().name()).isEqualTo("GET");
                String body = switch (uri.getPath()) {
                    case "/v1/me" -> "{\"id\":\"writer\"}";
                    case "/v1/files/abc123/meta" -> """
                            {"file":{"name":"Checkout","editorType":"figma","version":"41","last_touched_at":"2027-01-01T10:00:00Z"}}
                            """;
                    case "/v1/files/abc123/nodes" -> FigmaCourseTest.NODE;
                    case "/v1/images/abc123" -> FigmaCourseTest.IMAGE;
                    default -> throw new AssertionError("Unexpected Figma request to "+uri.getPath());
                };
                return Mono.just(ClientResponse.create(HttpStatus.OK).body(body).build());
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
        assertThat(frame.at("/parts/3/content").asString()).isEqualTo("data:image/png;base64,"+FigmaCourseTest.PNG);
        var reader = reads.bind(workspace.getId(),connection.getId(),0,Purpose.WORK);
        var link = URI.create("https://www.figma.com/design/abc123/Payment?node-id=6-7");
        var target = reader.resolve(link).orElseThrow();
        assertThat(target.address().item()).isEqualTo(item);
        assertThat(reader.open(target.address())).isInstanceOfSatisfying(Content.class,content ->
                assertThat(content.value().parts().getLast().content()).isEqualTo("data:image/png;base64,"+FigmaCourseTest.PNG));
        http.delete().uri("/workspaces/figma-file"+setup+"/selections/"+selection.path("id").asString())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-"+admin))
                .exchange().expectStatus().isNoContent();
        assertThat(reader.match(link)).isEmpty();
        assertThat(get(files,member).path("files").size()).isZero();
        http.get().uri("/workspaces/figma-file"+path).headers(headers -> headers.setBearerAuth("mock-jwt-member-"+member))
                .exchange().expectStatus().isNotFound();
    }
}
