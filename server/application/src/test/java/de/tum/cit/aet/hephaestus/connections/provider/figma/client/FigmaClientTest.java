package de.tum.cit.aet.hephaestus.connections.provider.figma.client;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.figma.FigmaNodes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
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
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.json.JsonMapper;

/** Synthetic fixtures follow @figma/rest-api-spec 0.47.0. Both throttle examples come from the rate-limit docs. */
@Tag("unit")
class FigmaClientTest {

    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");
    private static final String TOKEN = "sentinel-private-token";
    private final MockWebServer figma = new MockWebServer();
    private final MockEnvironment environment = new MockEnvironment();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private FigmaClient client;
    private FigmaProperties properties;

    @BeforeEach
    void start() throws Exception {
        figma.start();
        environment.setActiveProfiles("dev");
        environment.setProperty(
                "hephaestus.integration.figma.api-base-url",
                figma.url("/").toString().replaceFirst("/$", ""));
        properties = Binder.get(environment).bindOrCreate("hephaestus.integration.figma", FigmaProperties.class);
        client = new FigmaClient(WebClient.builder(), clock, properties, environment);
    }

    @AfterEach
    void stop() {
        figma.close();
    }

    private FigmaClient reply(int status, String body) {
        figma.enqueue(new MockResponse.Builder()
                .code(status)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build());
        return client;
    }

    private String fixture(String name) throws IOException {
        return new ClassPathResource("figma/" + name + ".json").getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldUseOnlyTheCurrentBearerAndKeepSecretsOutOfLogs(CapturedOutput output) throws Exception {
        reply(200, fixture("me"));
        reply(200, fixture("me"));
        var expected = new FigmaReply.Ok<>(new FigmaClient.Me("7", "Example"));
        assertThat(client.me(TOKEN)).isEqualTo(expected);
        assertThat(client.me("second")).isEqualTo(expected);
        assertThat(reply(401, "private-response").me(TOKEN)).isEqualTo(new FigmaReply.Unauthorized<>());
        for (String token : List.of(TOKEN, "second", TOKEN)) {
            var request = figma.takeRequest();
            assertThat(request.getTarget()).isEqualTo("/v1/me");
            assertThat(request.getHeaders().get("Authorization")).isEqualTo("Bearer " + token);
        }
        assertThat(output).doesNotContain(TOKEN, "private-response", "unused@example.invalid");
    }

    @Test
    void shouldDropCreatorAndLastEditorAndAllowAbsentMetadata() throws Exception {
        assertThat(reply(200, fixture("meta")).meta(TOKEN, "sample"))
                .isEqualTo(new FigmaReply.Ok<>(new FigmaClient.Meta("42", NOW, "figjam", "owner", "plan_edit")));
        assertThat(figma.takeRequest().getTarget()).isEqualTo("/v1/files/sample/meta");
        assertThat(reply(200, """
                {"file":{"role":null,"link_access":null,"last_touched_at":"2026-01-02T03:04:05Z","editorType":"figma"}}
                """).meta(TOKEN, "sample"))
                .isEqualTo(new FigmaReply.Ok<>(new FigmaClient.Meta(null, NOW, "figma", null, null)));
        assertThat(reply(200, """
                {"file":{"role":{},"last_touched_at":"2026-01-02T03:04:05Z","editorType":"figma"}}
                """).meta(TOKEN, "sample")).isEqualTo(new FigmaReply.Unexpected<>(200));
    }

    @Test
    void shouldPageOnTheSameFileAndKeepOnlyTheSaverId() throws Exception {
        var page = new FigmaClient.Versions(
                List.of(
                        new FigmaClient.Version("42", NOW, null, "7"),
                        new FigmaClient.Version("41", NOW.minusSeconds(86400), "Review", "8")),
                "before=41%2B%2F%3D&page_size=2",
                null);
        String body = fixture("versions")
                .replace("https://api.figma.com/", figma.url("/").toString());
        reply(200, body);
        reply(200, body);
        assertThat(client.versions(TOKEN, "sample", null)).isEqualTo(new FigmaReply.Ok<>(page));
        assertThat(client.versions(TOKEN, "sample", page.prevPage())).isEqualTo(new FigmaReply.Ok<>(page));
        assertThat(figma.takeRequest().getTarget()).isEqualTo("/v1/files/sample/versions");
        assertThat(figma.takeRequest().getTarget())
                .isEqualTo("/v1/files/sample/versions?before=41%2B%2F%3D&page_size=2");
        assertThat(reply(200, fixture("versions").replace("api.figma.com", "outside.invalid"))
                        .versions(TOKEN, "sample", null))
                .isEqualTo(new FigmaReply.Unexpected<>(200));
    }

    @Test
    void shouldReadTheRequestedVersionAndDistinguishANullNode() throws Exception {
        var result = reply(200, fixture("nodes")).nodes(TOKEN, "sample", List.of("1:2"), "42");
        var node = ((FigmaReply.Ok<FigmaNodes>) result).value().nodes().get("1:2");
        assertThat(node).isNotNull();
        assertThat(node.document().path("name").asString()).isEqualTo("Sample");
        assertThat(node.components().path("2:1").path("key").asString()).isEqualTo("widget");
        assertThat(node.styles().path("3:1").path("key").asString()).isEqualTo("primary");
        assertThat(figma.takeRequest().getTarget()).isEqualTo("/v1/files/sample/nodes?ids=1%3A2&version=42");
        assertThat(reply(200, fixture("missing")).nodes(TOKEN, "sample", List.of("1:2"), "42"))
                .isEqualTo(new FigmaReply.NodeMissing<>("1:2"));
        assertThat(reply(200, fixture("nodes")).nodes(TOKEN, "sample", List.of("1:2"), "43"))
                .isEqualTo(new FigmaReply.Unexpected<>(200));
    }

    @Test
    void shouldKeepOnlyTheIdsOfComponentSets() throws Exception {
        var result = reply(200, fixture("shared-design")).nodes(TOKEN, "sample", List.of("0:1"), "42");
        var nodes = ((FigmaReply.Ok<FigmaNodes>) result).value();
        var page = nodes.nodes().get("0:1");
        assertThat(page).isNotNull();
        assertThat(page.componentSetIds()).containsExactlyInAnyOrder("2:3", "3:1");
        assertThat(new JsonMapper().writeValueAsString(nodes)).doesNotContain("Private set", "Private description");
    }

    @Test
    void shouldRejectAnUnverifiableComponentSetMap() throws Exception {
        var malformed = fixture("nodes").replace("\"componentSets\":{}", "\"componentSets\":{\"5:1\":42}");
        assertThat(reply(200, malformed).nodes(TOKEN, "sample", List.of("1:2"), "42"))
                .isEqualTo(new FigmaReply.Unexpected<>(200));
    }

    @Test
    void shouldSkipAnEmptySelectionAndReadSeveralIdsTogether() throws Exception {
        assertThat(client.nodes(TOKEN, "sample", List.of(), "42"))
                .isEqualTo(new FigmaReply.Ok<>(new FigmaNodes(Map.of())));
        assertThat(figma.getRequestCount()).isZero();

        var result = reply(200, fixture("nodes")).nodes(TOKEN, "sample", List.of("1:2", "1:3"), "42");
        assertThat(((FigmaReply.Ok<FigmaNodes>) result).value().nodes()).containsOnlyKeys("1:2", "1:3");
        assertThat(figma.takeRequest().getTarget()).isEqualTo("/v1/files/sample/nodes?ids=1%3A2%2C1%3A3&version=42");
    }

    @Test
    void shouldRefuseAnOversizeBodyEvenWhenItContainsValidJson() {
        String body = "{\"id\":\"7\",\"handle\":\"Example\"}" + " ".repeat(16 * 1024 * 1024);
        assertThat(reply(200, body).me(TOKEN)).isEqualTo(new FigmaReply.Unexpected<>(200));
    }

    @Test
    void shouldNeverFollowARedirectWithTheBearer() {
        figma.enqueue(new MockResponse.Builder()
                .code(302)
                .addHeader("Location", figma.url("/elsewhere").toString())
                .build());
        reply(200, "{}");
        assertThat(client.me(TOKEN)).isEqualTo(new FigmaReply.Unexpected<>(302));
        assertThat(figma.getRequestCount()).isOne();
    }

    @Test
    void shouldUseTheSharedWaitWhenTheProviderGivesNoDeadline() {
        assertThat(reply(429, "").me(TOKEN))
                .isEqualTo(new FigmaReply.Throttle<>(
                        new ProviderReply.Throttled(NOW.plus(ProviderReply.UNNAMED_WAIT)), null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"low", "high"})
    void shouldReturnTheProviderDeadlineWithTheSeatAndPlan(String type) {
        figma.enqueue(new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "90")
                .addHeader("X-Figma-Rate-Limit-Type", type)
                .addHeader("X-Figma-Plan-Tier", "professional")
                .build());
        assertThat(client.me(TOKEN))
                .isEqualTo(new FigmaReply.Throttle<>(
                        new ProviderReply.Throttled(NOW.plusSeconds(90)), type, "professional"));
    }

    @Test
    void shouldDistinguishAccessLossAbsenceAndTemporaryFailures() {
        assertThat(reply(403, "").me(TOKEN)).isEqualTo(new FigmaReply.AccessLost<>());
        assertThat(reply(404, "").meta(TOKEN, "sample")).isEqualTo(new FigmaReply.FileGone<>());
        assertThat(reply(503, "").me(TOKEN)).isEqualTo(new FigmaReply.Retryable<>());
        figma.enqueue(new MockResponse.Builder()
                .headersDelay(500, TimeUnit.MILLISECONDS)
                .build());
        var impatient = WebClient.builder()
                .filter((request, next) -> next.exchange(request).timeout(Duration.ofMillis(50)));
        assertThat(new FigmaClient(impatient, clock, properties, environment).me(TOKEN))
                .isEqualTo(new FigmaReply.Retryable<>());
    }

    @Test
    void pinnedAppUsesTheConfiguredConsentAndApiOrigins() {
        var app = client.registration("https://figma.example");
        assertThat(app.id()).isEqualTo("figma");
        assertThat(app.scopes()).isEqualTo("current_user:read file_content:read file_versions:read");
        assertThat(app.authorizationUri()).isEqualTo("https://figma.example/oauth");
        assertThat(app.tokenUri()).isEqualTo(figma.url("/v1/oauth/token").toString());
        assertThat(app.userInfoUri()).isEqualTo(figma.url("/v1/me").toString());
    }

    @Test
    void missingHandleStillIdentifiesTheAccountWithoutEmailOrImage() {
        var user = reply(
                        200,
                        "{\"id\":\"stable-id\",\"email\":\"private@example.test\",\"img_url\":\"https://example.test/portrait\"}")
                .profile(TOKEN)
                .orElseThrow();
        assertThat(user.id()).isEqualTo("stable-id");
        assertThat(user.confirmation()).isEqualTo("Figma account");
        assertThat(user.toString()).doesNotContain("private@example.test", "portrait");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "{}", "{\"id\":7,\"handle\":\"Example\"}", "{\"id\":\"7\",\"handle\":[]}"})
    void shouldRefuseMalformedOrCoercibleReplies(String body) {
        assertThat(reply(200, body).me(TOKEN)).isEqualTo(new FigmaReply.Unexpected<>(200));
    }
}
