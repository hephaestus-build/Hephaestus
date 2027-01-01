package de.tum.cit.aet.hephaestus.context.connections.integrations.calls.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.InetAddress;
import java.util.List;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;

class ScmPublicProfilesTest extends BaseUnitTest {
    @Test
    void shouldShowOnlyAnExactUsernameWithItsStableSubject() throws Exception {
        try (var server = new MockWebServer()) {
            server.start(InetAddress.getLoopbackAddress(), 0);
            String base = "http://127.0.0.1:" + server.getPort();
            var users = users(base);
            server.enqueue(json("""
                    {"id":42,"login":"Ada","name":"Ada Example","avatar_url":"https://avatars.example.org/42"}
                    """));
            var result = users.lookup(IdentityProviderType.GITHUB, base, "ada");
            assertThat(result.subject()).isEqualTo("42");
            assertThat(result.username()).isEqualTo("Ada");
            assertThat(result.name()).isEqualTo("Ada Example");
            assertThat(result.avatarUrl()).isEqualTo("https://avatars.example.org/42");
            assertThat(server.takeRequest().getUrl().encodedPath()).isEqualTo("/api/v3/users/ada");
            server.enqueue(json("""
                    [{"id":43,"username":"ada","avatar_url":"javascript:invalid"}]
                    """));
            var user = users.lookup(IdentityProviderType.GITLAB, base, "ada");
            assertThat(user.subject()).isEqualTo("43");
            assertThat(user.avatarUrl()).isNull();
            var request = server.takeRequest().getUrl();
            assertThat(request.encodedPath()).isEqualTo("/api/v4/users");
            assertThat(request.queryParameter("username")).isEqualTo("ada");
            assertThat(ScmPublicProfiles.endpoint(IdentityProviderType.GITHUB, "https://github.com", "ada")
                            .toString())
                    .isEqualTo("https://api.github.com/users/ada");
        }
    }

    @Test
    void shouldRejectMismatchesRedirectsAndInvalidSubjects() throws Exception {
        try (var server = new MockWebServer()) {
            server.start(InetAddress.getLoopbackAddress(), 0);
            String base = "http://127.0.0.1:" + server.getPort();
            var users = users(base);
            for (String body : List.of(
                    "[]",
                    "[{\"id\":42,\"username\":\"other\"}]",
                    "[{\"username\":\"ada\"}]",
                    "[{\"id\":42,\"username\":\"ada\"},{\"id\":43,\"username\":\"ada\"}]")) {
                server.enqueue(json(body));
                assertThatThrownBy(() -> users.lookup(IdentityProviderType.GITLAB, base, "ada"))
                        .isInstanceOf(ResponseStatusException.class);
            }
            server.enqueue(new MockResponse.Builder()
                    .code(302)
                    .addHeader("Location", base + "/elsewhere")
                    .build());
            assertThatThrownBy(() -> users.lookup(IdentityProviderType.GITHUB, base, "ada"))
                    .isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> users.lookup(IdentityProviderType.OIDC, base, "ada"))
                    .isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> users.lookup(IdentityProviderType.GITHUB, base, "../ada"))
                    .isInstanceOf(ResponseStatusException.class);
            assertThat(server.getRequestCount()).isEqualTo(5);
        }
    }

    private static MockResponse json(String body) {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    private static ScmPublicProfiles users(String origin) {
        var environment = new MockEnvironment().withProperty("hephaestus.e2e.scm-origin", origin);
        environment.setActiveProfiles("e2e");
        return new ScmPublicProfiles(
                new ScmServerEndpointPolicy(environment, new ScmEgressProperties(List.of())), WebClient.builder());
    }
}
