package de.tum.cit.aet.hephaestus.accounts.signin.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.reactive.function.client.WebClient;

/** The fixture follows @figma/rest-api-spec 0.47.0. */
@Tag("unit")
class FigmaAppTest {
    private static final String TOKEN = "sentinel-private-token";

    private final MockWebServer figma = new MockWebServer();
    private FigmaApp app;

    @BeforeEach
    void start() throws Exception {
        figma.start();
        app = app(WebClient.builder());
    }

    @AfterEach
    void stop() {
        figma.close();
    }

    private FigmaApp app(WebClient.Builder builder) {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        return new FigmaApp(
                builder, new FigmaAppProperties(figma.url("/").toString().replaceFirst("/$", "")), environment);
    }

    private FigmaApp reply(int status, String body) {
        figma.enqueue(new MockResponse.Builder()
                .code(status)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build());
        return app;
    }

    private static String me() throws IOException {
        return new ClassPathResource("integrations/figma/me.json").getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void shouldUseTheConfiguredConsentAndApiOrigins() {
        var registration = app.registration("https://figma.example");
        assertThat(registration.id()).isEqualTo("figma");
        assertThat(registration.scopes()).isEqualTo("current_user:read file_content:read file_versions:read");
        assertThat(registration.authorizationUri()).isEqualTo("https://figma.example/oauth");
        assertThat(registration.tokenUri())
                .isEqualTo(figma.url("/v1/oauth/token").toString());
        assertThat(registration.userInfoUri()).isEqualTo(figma.url("/v1/me").toString());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldUseOnlyTheCurrentBearerAndKeepSecretsOutOfLogs(CapturedOutput output) throws Exception {
        reply(200, me());
        reply(200, me());
        var expected = new FigmaApp.Profile("7", "Example");
        assertThat(app.profile(TOKEN)).contains(expected);
        assertThat(app.profile("second")).contains(expected);
        assertThat(reply(401, "private-response").profile(TOKEN)).isEmpty();
        for (String token : List.of(TOKEN, "second", TOKEN)) {
            var request = figma.takeRequest();
            assertThat(request.getTarget()).isEqualTo("/v1/me");
            assertThat(request.getHeaders().get("Authorization")).isEqualTo("Bearer " + token);
        }
        assertThat(output).doesNotContain(TOKEN, "private-response", "unused@example.invalid");
    }

    @Test
    void shouldIdentifyTheAccountWithoutAHandleAndDropEmailAndImage() {
        var user = reply(
                        200,
                        "{\"id\":\"stable-id\",\"email\":\"private@example.test\",\"img_url\":\"https://example.test/portrait\"}")
                .profile(TOKEN)
                .orElseThrow();
        assertThat(user).isEqualTo(new FigmaApp.Profile("stable-id", "Figma account"));
        assertThat(user.toString()).doesNotContain("stable-id");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{",
                "{}",
                "{\"id\":\" \"}",
                "{\"id\":7,\"handle\":\"Example\"}",
                "{\"id\":\"7\",\"handle\":[]}",
                "{\"id\":\"7\",\"id\":\"8\"}",
                "{\"id\":\"7\"} {}"
            })
    void shouldGiveNoProfileForAMalformedOrCoercibleReply(String body) {
        assertThat(reply(200, body).profile(TOKEN)).isEmpty();
    }

    @Test
    void shouldGiveNoProfileForAnOversizeBody() throws Exception {
        assertThat(reply(200, me() + " ".repeat(1024 * 1024)).profile(TOKEN)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 429, 503})
    void shouldGiveNoProfileWhenFigmaRefuses(int status) {
        assertThat(reply(status, "").profile(TOKEN)).isEmpty();
    }

    @Test
    void shouldGiveNoProfileWhenFigmaDoesNotAnswer() {
        figma.enqueue(new MockResponse.Builder()
                .headersDelay(500, TimeUnit.MILLISECONDS)
                .build());
        var impatient = WebClient.builder()
                .filter((request, next) -> next.exchange(request).timeout(Duration.ofMillis(50)));
        assertThat(app(impatient).profile(TOKEN)).isEmpty();
    }

    @Test
    void shouldNeverFollowARedirectWithTheBearer() throws Exception {
        figma.enqueue(new MockResponse.Builder()
                .code(302)
                .addHeader("Location", figma.url("/elsewhere").toString())
                .build());
        reply(200, me());
        assertThat(app.profile(TOKEN)).isEmpty();
        assertThat(figma.getRequestCount()).isOne();
    }
}
