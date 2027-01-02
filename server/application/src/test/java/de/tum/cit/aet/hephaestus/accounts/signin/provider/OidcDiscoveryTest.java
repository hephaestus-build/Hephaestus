package de.tum.cit.aet.hephaestus.accounts.signin.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.InetAddress;
import java.util.List;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.reactive.ClientHttpConnector;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

class OidcDiscoveryTest extends BaseUnitTest {

    @Test
    void shouldReadTheDocumentOfTheIssuer() throws Exception {
        try (var issuer = new MockWebServer()) {
            issuer.start(InetAddress.getLoopbackAddress(), 0);
            String origin = "http://127.0.0.1:" + issuer.getPort();
            String realm = origin + "/realms/course";
            issuer.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body("""
                            {"issuer":"%1$s","authorization_endpoint":"%1$s/auth","token_endpoint":"%1$s/token","jwks_uri":"%1$s/keys"}
                            """.formatted(realm))
                    .build());

            var result = discovery(simulator(origin)).discover(realm);

            assertThat(result.endpoints())
                    .isEqualTo(new OidcDiscovery.Endpoints(realm, realm + "/auth", realm + "/token", realm + "/keys"));
            assertThat(issuer.takeRequest().getUrl().encodedPath())
                    .isEqualTo("/realms/course/.well-known/openid-configuration");
        }
    }

    @Test
    void shouldFollowNoRedirectToAnotherServer() throws Exception {
        try (var issuer = new MockWebServer();
                var other = new MockWebServer()) {
            issuer.start(InetAddress.getLoopbackAddress(), 0);
            other.start(InetAddress.getLoopbackAddress(), 0);
            issuer.enqueue(new MockResponse.Builder()
                    .code(302)
                    .addHeader("Location", other.url("/secret").toString())
                    .build());
            String origin = "http://127.0.0.1:" + issuer.getPort();

            assertThat(discovery(simulator(origin)).discover(origin).endpoints())
                    .isNull();

            assertThat(issuer.getRequestCount()).isEqualTo(1);
            assertThat(other.getRequestCount()).isZero();
        }
    }

    /** The policy guards each connection by its address. {@code ScmServerEndpointPolicyTest} shows what it refuses. */
    @Test
    void shouldConnectOnlyThroughTheGuardOfThePolicy() throws Exception {
        try (var issuer = new MockWebServer()) {
            issuer.start(InetAddress.getLoopbackAddress(), 0);
            issuer.enqueue(new MockResponse.Builder().body("{}").build());
            String origin = "http://127.0.0.1:" + issuer.getPort();
            var endpoints = spy(simulator(origin));
            ClientHttpConnector guard = (method, uri, request) -> Mono.error(new IllegalStateException("refused"));
            when(endpoints.connector()).thenReturn(guard);

            assertThat(discovery(endpoints).discover(origin).endpoints()).isNull();

            assertThat(issuer.getRequestCount()).isZero();
        }
    }

    private static OidcDiscovery discovery(ScmServerEndpointPolicy endpoints) {
        return new OidcDiscovery(endpoints, WebClient.builder(), new ObjectMapper());
    }

    /** The simulator is the one address that may use plain HTTP and loopback. */
    private static ScmServerEndpointPolicy simulator(String origin) {
        var environment = new MockEnvironment().withProperty("hephaestus.e2e.scm-origin", origin);
        environment.setActiveProfiles("e2e");
        return new ScmServerEndpointPolicy(environment, new ScmEgressProperties(List.of()));
    }
}
