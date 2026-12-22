package de.tum.cit.aet.hephaestus.connections.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetricNames;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandlerRegistry;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.inbox.WebhookEventFilter;
import de.tum.cit.aet.hephaestus.connections.provider.SubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabSubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.OutlineSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.OutlineSubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.slack.webhook.SlackSubjectParser;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceControllerAdvice;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Unit tests for {@link WebhookIngestPipeline}. Drives the verify → derive → publish
 * path with mock verifiers + derivers so we can assert what hits provider inbox.
 *
 * <p>The tests are deliberately independent of the production GitHub/GitLab verifier
 * implementations — they validate the PIPELINE wiring, not the per-kind crypto.
 * The crypto adapters are covered in their own test classes.
 */
@Tag("unit")
@ExtendWith(OutputCaptureExtension.class)
class WebhookIngestPipelineTest extends BaseUnitTest {

    @Mock
    private ProviderEventReceiver publisher;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName(
            "a large delivery with a valid signature gets 503 when its parse does not fit, and nothing is published")
    void refusesALargeDeliveryThatDoesNotFitAfterItsSignature() {
        WebhookInFlightBudget budget = new WebhookInFlightBudget(1024, 1024, Duration.ofMillis(1));
        MeterRegistry meters = new SimpleMeterRegistry();
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())),
                List.of(stubDeriver(IntegrationKind.GITHUB, "github.acme.repo.push", "github-DEADBEEF")),
                List.of(),
                budget,
                meters);
        byte[] large = new byte[(int) WebhookInFlightBudget.SMALL_BODY_BYTES + 1];

        try (WebhookInFlightBudget.Holding held = budget.forPublishing()) {
            assertThat(held.add(1024)).isTrue();

            ResponseEntity<?> refused =
                    pipeline.handle(IntegrationKind.GITHUB, large, headers("X-GitHub-Event", "push"));

            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(refused.getHeaders().getFirst("Retry-After")).isEqualTo("30");
        }
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
        assertThat(meters.get(ConnectionMetricNames.WEBHOOK_REJECTED)
                        .tag("reason", "busy")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("a small delivery with a valid signature does not wait for the budget")
    void aSmallDeliveryDoesNotCountAgainstTheBudget() {
        WebhookInFlightBudget budget = new WebhookInFlightBudget(1024, 1024, Duration.ofMillis(1));
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())),
                List.of(stubDeriver(IntegrationKind.GITHUB, "github.acme.repo.push", "github-DEADBEEF")),
                List.of(),
                budget,
                new SimpleMeterRegistry());

        try (WebhookInFlightBudget.Holding held = budget.forPublishing()) {
            assertThat(held.add(1024)).isTrue();

            ResponseEntity<?> accepted = pipeline.handle(
                    IntegrationKind.GITHUB,
                    "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8),
                    headers("X-GitHub-Event", "push"));

            assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        }
    }

    @Test
    @DisplayName("verified webhook is published to the inbox with kind-derived subject + dedup-id")
    void publishesOnVerified() {
        SubjectKeyDeriver deriver = stubDeriver(IntegrationKind.GITHUB, "github.acme.repo.push", "github-DEADBEEF");
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())),
                List.of(deriver),
                List.of());

        Map<String, String> headers = headers("X-GitHub-Event", "push", "X-GitHub-Delivery", "DEADBEEF");
        ResponseEntity<?> resp = pipeline.handle(
                IntegrationKind.GITHUB, "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8), headers);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(resp.getBody()).isEqualTo(Map.of("status", "ok"));
        ArgumentCaptor<Map<String, String>> stored = headersCaptor();
        verify(publisher)
                .receive(
                        eq(IntegrationKind.GITHUB),
                        eq("github.acme.repo.push"),
                        eq("github-DEADBEEF"),
                        stored.capture(),
                        eq("{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8)));
        assertThat(stored.getValue())
                .as("what the adapter read from the signed payload, and no header of the request")
                .isEqualTo(Map.of("From-Payload", "opened"));
    }

    @Test
    @DisplayName("verified Outline webhook body → outline.<sub>.<event> subject in the inbox")
    void publishesOutlineOnVerified() {
        // Real Outline deriver so the body → subject/dedup derivation is exercised end to end through
        // the pipeline.
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.OUTLINE, new VerificationResult.Verified())),
                List.of(new OutlineSubjectKeyDeriver(objectMapper)),
                List.of());

        byte[] body =
                "{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\",\"payload\":{\"id\":\"doc-9\"}}"
                        .getBytes(StandardCharsets.UTF_8);
        ResponseEntity<?> resp = pipeline.handle(IntegrationKind.OUTLINE, body, headers());

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        ArgumentCaptor<String> delivery = ArgumentCaptor.forClass(String.class);
        verify(publisher)
                .receive(
                        eq(IntegrationKind.OUTLINE),
                        eq("outline.sub-1.documents~update"),
                        delivery.capture(),
                        any(),
                        any());
        assertThat(delivery.getValue()).startsWith("outline-");
    }

    @Test
    void anAuthenticatedRouteNeedsNoSharedPathDeriver() {
        // GitLab's connection route derives its own subject and dedup id; the kind has no SubjectKeyDeriver bean.
        WebhookIngestPipeline pipeline = pipeline(List.of(), List.of(), List.of());

        ResponseEntity<?> resp = pipeline.publishAuthenticated(
                IntegrationKind.GITLAB,
                "{\"object_kind\":\"push\"}".getBytes(StandardCharsets.UTF_8),
                headers(),
                payload -> "gitlab.?connection.7." + payload.path("object_kind").asString(),
                "gitlab-c7-abc",
                Map.of("Hephaestus-Route-Workspace", "3"));

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        ArgumentCaptor<Map<String, String>> stored = headersCaptor();
        verify(publisher)
                .receive(
                        eq(IntegrationKind.GITLAB),
                        eq("gitlab.?connection.7.push"),
                        eq("gitlab-c7-abc"),
                        stored.capture(),
                        any());
        assertThat(stored.getValue()).containsEntry("Hephaestus-Route-Workspace", "3");
    }

    @Test
    void invalidSignatureBlocksPublishAndIsCounted() {
        MeterRegistry meters = new SimpleMeterRegistry();
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Invalid("signature-mismatch"))),
                List.of(stubDeriver(IntegrationKind.GITHUB, "s", "d")),
                List.of(),
                new WebhookInFlightBudget(1024, 1024, Duration.ofMillis(1)),
                meters);
        assertThat(unverified(meters)).as("exported before the first refusal").isZero();

        ResponseEntity<?> resp =
                pipeline.handle(IntegrationKind.GITHUB, "{}".getBytes(StandardCharsets.UTF_8), headers());

        assertProblem(resp, HttpStatus.UNAUTHORIZED, "invalid");
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
        assertThat(unverified(meters)).isEqualTo(1);
    }

    private static double unverified(MeterRegistry meters) {
        return meters.get(ConnectionMetricNames.WEBHOOK_REJECTED)
                .tags("provider", "github", "reason", "unverified")
                .counter()
                .count();
    }

    /** Figma sends no events today. No shared code names it here, so its adapter alone opens the address. */
    @ParameterizedTest
    @ValueSource(strings = {"figma", "FIGMA", "Figma"})
    void shouldServeTheSharedAddressOfAnyProviderWhenItsAdapterVerifiesDeliveries(String path) {
        var pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.FIGMA, new VerificationResult.Verified())), List.of(), List.of());

        assertThat(pipeline.servedAt(path)).contains(IntegrationKind.FIGMA);
    }

    @ParameterizedTest
    @ValueSource(strings = {"slack", "gitlab", "bitbucket", "../../etc/passwd", "GITHUB; DROP TABLE", ""})
    void shouldAnswer404WhenNoAdapterVerifiesDeliveriesAtTheSharedAddress(String path) throws IOException {
        var pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())), List.of(), List.of());

        var response = new WebhookController(pipeline).ingest(path, mock(HttpServletRequest.class));

        assertProblem(response, HttpStatus.NOT_FOUND, "unknown integration kind: " + path);
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    void missingDeriver() {
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())), List.of(), List.of());

        ResponseEntity<?> resp =
                pipeline.handle(IntegrationKind.GITHUB, "{}".getBytes(StandardCharsets.UTF_8), headers());

        assertProblem(resp, HttpStatus.NOT_IMPLEMENTED, "no subject deriver for GITHUB");
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    void shouldAnswer503AndNameTheCauseWhenTheInboxCannotStore(CapturedOutput output) {
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())),
                List.of(stubDeriver(IntegrationKind.GITHUB, "github.foo.bar.push", "github-uuid")),
                List.of());
        doThrow(new CannotGetJdbcConnectionException("database down"))
                .when(publisher)
                .receive(any(), any(), any(), any(), any());

        ResponseEntity<?> resp =
                pipeline.handle(IntegrationKind.GITHUB, "{}".getBytes(StandardCharsets.UTF_8), headers());

        assertProblem(resp, HttpStatus.SERVICE_UNAVAILABLE, "store-failed");
        assertThat(output.getAll()).contains("cause=org.springframework.jdbc.CannotGetJdbcConnectionException");
    }

    @Test
    void invalidJsonBlocksPublish() {
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())),
                List.of(stubDeriver(IntegrationKind.GITHUB, "s", "d")),
                List.of());

        ResponseEntity<?> resp =
                pipeline.handle(IntegrationKind.GITHUB, "not json".getBytes(StandardCharsets.UTF_8), headers());

        assertProblem(resp, HttpStatus.BAD_REQUEST, "invalid-json");
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @MethodSource("payloadsThatCannotBeStoredAsUtf8Text")
    void shouldRejectPayloadsThatCannotBeReadAsPostgresUtf8Text(byte[] body) {
        MeterRegistry meters = new SimpleMeterRegistry();
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())),
                List.of(stubDeriver(IntegrationKind.GITHUB, "github.foo.bar.push", "github-uuid")),
                List.of(),
                WebhookInFlightBudget.forHeap(Runtime.getRuntime().maxMemory()),
                meters);

        var response = pipeline.handle(IntegrationKind.GITHUB, body, headers());

        assertProblem(response, HttpStatus.BAD_REQUEST, "invalid-json");
        assertThat(meters.get(ConnectionMetricNames.WEBHOOK_REJECTED)
                        .tags("provider", "github", "reason", "invalid-json")
                        .counter()
                        .count())
                .isEqualTo(1);
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    private static Stream<byte[]> payloadsThatCannotBeStoredAsUtf8Text() {
        return Stream.of(
                "{}".getBytes(StandardCharsets.UTF_16),
                "{}".getBytes(StandardCharsets.UTF_16BE),
                "{}".getBytes(StandardCharsets.UTF_16LE),
                new byte[] {0, 0, 0, '{', 0, 0, 0, '}'},
                new byte[] {'{', 0, 0, 0, '}', 0, 0, 0},
                new byte[] {'{', '}', 0},
                "{\"x\":\"\\u0000\"}".getBytes(StandardCharsets.UTF_8),
                "{\"\\u0000\":\"value\"}".getBytes(StandardCharsets.UTF_8),
                "{\"x\":[{\"nested\":\"\\ud800\"}]}".getBytes(StandardCharsets.UTF_8),
                "{\"x\":\"\\udc00\"}".getBytes(StandardCharsets.UTF_8),
                new byte[] {'{', '"', 'x', '"', ':', '"', (byte) 0xc0, (byte) 0xaf, '"', '}'},
                new byte[] {'{', '"', 'x', '"', ':', '"', (byte) 0xed, (byte) 0xa0, (byte) 0x80, '"', '}'});
    }

    @Test
    void shouldKeepValidNonAsciiUtf8PayloadsUnchanged() {
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())),
                List.of(stubDeriver(IntegrationKind.GITHUB, "github.foo.bar.push", "github-uuid")),
                List.of());
        byte[] body = "{\"message\":\"Grüße 🌍 \\\\u0000\"}".getBytes(StandardCharsets.UTF_8);

        var response = pipeline.handle(IntegrationKind.GITHUB, body, headers());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        verify(publisher).receive(any(), any(), any(), any(), eq(body));
    }

    @Test
    void shouldAnswer503AndPublishNothingWhenAPublishGateCannotRead() {
        WebhookEventFilter filter = new WebhookEventFilter() {
            @Override
            public IntegrationKind kind() {
                return IntegrationKind.SLACK;
            }

            @Override
            public Decision evaluate(JsonNode payload, Map<String, String> headers) {
                throw new CannotGetJdbcConnectionException("database down");
            }
        };
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.SLACK, new VerificationResult.Verified())),
                List.of(stubDeriver(IntegrationKind.SLACK, "slack.T.C.message", "slack-Ev1")),
                List.of(filter));

        ResponseEntity<?> resp = pipeline.handle(
                IntegrationKind.SLACK,
                "{\"event\":{\"type\":\"message\"}}".getBytes(StandardCharsets.UTF_8),
                headers());

        assertProblem(resp, HttpStatus.SERVICE_UNAVAILABLE, "gate-unavailable");
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    void publishGateCanDropVerifiedWebhookBeforeDurablePublish() {
        WebhookEventFilter filter = new WebhookEventFilter() {
            @Override
            public IntegrationKind kind() {
                return IntegrationKind.SLACK;
            }

            @Override
            public Decision evaluate(JsonNode payload, Map<String, String> headers) {
                return Decision.drop("not-consented");
            }
        };
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.SLACK, new VerificationResult.Verified())),
                List.of(stubDeriver(IntegrationKind.SLACK, "slack.T.C.message", "slack-Ev1")),
                List.of(filter));

        ResponseEntity<?> resp = pipeline.handle(
                IntegrationKind.SLACK,
                "{\"event\":{\"type\":\"message\"}}".getBytes(StandardCharsets.UTF_8),
                headers());

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(resp.getBody()).isEqualTo(Map.of("status", "dropped"));
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("stale-timestamp verdict → 401")
    void shouldRejectWith401WhenTimestampIsStale() {
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.SLACK, new VerificationResult.StaleTimestamp(900L))),
                List.of(),
                List.of());

        ResponseEntity<?> resp =
                pipeline.handle(IntegrationKind.SLACK, "{}".getBytes(StandardCharsets.UTF_8), headers());

        // All auth failures (missing / bad signature / stale) collapse to opaque 401 so
        // attackers can't probe the signing scheme through status-code side channels.
        assertProblem(resp, HttpStatus.UNAUTHORIZED, "stale-timestamp");
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    void respondImmediatelyShortCircuits() {
        byte[] echoBody = "challenge-ack".getBytes(StandardCharsets.UTF_8);
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(
                        IntegrationKind.SLACK,
                        new VerificationResult.RespondImmediately(
                                200, "text/plain", echoBody, Map.of("X-Challenge", "ack")))),
                List.of(),
                List.of());

        ResponseEntity<?> resp =
                pipeline.handle(IntegrationKind.SLACK, "{}".getBytes(StandardCharsets.UTF_8), headers());

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.TEXT_PLAIN);
        assertThat(resp.getHeaders().getFirst("X-Challenge")).isEqualTo("ack");
        assertThat(resp.getBody()).isEqualTo(echoBody);
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @MethodSource("verifierFaults")
    void shouldAnswer500WithoutTheBodyWhenAVerifierFails(
            Function<String, RuntimeException> fault, CapturedOutput output) throws Exception {
        WebhookSignatureVerifier failing = new WebhookSignatureVerifier() {
            @Override
            public IntegrationKind kind() {
                return IntegrationKind.SLACK;
            }

            @Override
            public VerificationResult verify(WebhookRequest request) {
                throw fault.apply("Unexpected token in " + new String(request.body(), StandardCharsets.UTF_8));
            }
        };
        MeterRegistry meters = new SimpleMeterRegistry();
        WebhookIngestPipeline pipeline = pipeline(
                List.of(failing),
                List.of(stubDeriver(IntegrationKind.SLACK, "slack.T1.C1.message", "slack-Ev1")),
                List.of(),
                WebhookInFlightBudget.forHeap(Runtime.getRuntime().maxMemory()),
                meters);
        // Both advices that name generic types, in the order that the server gives them.
        var mvc = MockMvcBuilders.standaloneSetup(new WebhookController(pipeline))
                .setControllerAdvice(new WorkspaceControllerAdvice(), new GlobalControllerAdvice())
                .build();

        mvc.perform(post("/webhooks/slack").content("{\"text\":\"private-message-canary\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string(not(containsString("canary"))));

        assertThat(output.getAll())
                .contains("Signature check failed for kind=SLACK: "
                        + fault.apply("").getClass().getName())
                .doesNotContain("canary");
        assertThat(meters.get(ConnectionMetricNames.WEBHOOK_REJECTED)
                        .tags("provider", "slack", "reason", "unverified")
                        .counter()
                        .count())
                .as("a fault of the server is not a refused signature")
                .isZero();
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    private static Stream<Function<String, RuntimeException>> verifierFaults() {
        return Stream.of(
                IllegalArgumentException::new,
                IllegalStateException::new,
                NullPointerException::new,
                body -> new IllegalStateException("HmacSHA256 unavailable", new IOException(body)));
    }

    @Test
    void shouldKeepMissingSignatureCoarseAndBlockPublish() {
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.MissingSignature())),
                List.of(),
                List.of());

        ResponseEntity<?> response = pipeline.handle(IntegrationKind.GITHUB, new byte[0], headers());

        assertProblem(response, HttpStatus.UNAUTHORIZED, "missing-signature");
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    void shouldReturnSafeDetailWhenRequestBodyCannotBeRead() throws IOException {
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())), List.of(), List.of());
        WebhookController controller = new WebhookController(pipeline);
        HttpServletRequest request = mock(HttpServletRequest.class);
        doThrow(new IOException("private request data")).when(request).getInputStream();

        ResponseEntity<?> response = controller.ingest("github", request);

        assertProblem(response, HttpStatus.BAD_REQUEST, "could not read body");
        verify(publisher, never()).receive(any(), any(), any(), any(), any());
    }

    @Test
    void duplicateVerifierRejected() {
        assertThatThrownBy(() -> pipeline(
                        List.of(
                                stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified()),
                                stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Verified())),
                        List.of(),
                        List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate WebhookSignatureVerifier");
    }

    @Test
    void duplicateDeriverRejected() {
        assertThatThrownBy(() -> pipeline(
                        List.of(),
                        List.of(
                                stubDeriver(IntegrationKind.GITHUB, "s", "d"),
                                stubDeriver(IntegrationKind.GITHUB, "s", "d")),
                        List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate SubjectKeyDeriver");
    }

    private WebhookIngestPipeline pipeline(
            List<WebhookSignatureVerifier> verifiers,
            List<SubjectKeyDeriver> derivers,
            List<WebhookEventFilter> filters) {
        return pipeline(
                verifiers,
                derivers,
                filters,
                WebhookInFlightBudget.forHeap(Runtime.getRuntime().maxMemory()),
                new SimpleMeterRegistry());
    }

    private WebhookIngestPipeline pipeline(
            List<WebhookSignatureVerifier> verifiers,
            List<SubjectKeyDeriver> derivers,
            List<WebhookEventFilter> filters,
            WebhookInFlightBudget budget,
            MeterRegistry meters) {
        var registry = new ProviderEventHandlerRegistry(List.of(
                handler(IntegrationKind.GITHUB, "repository.push"),
                handler(IntegrationKind.GITLAB, "push"),
                handler(IntegrationKind.SLACK, "message"),
                handler(IntegrationKind.OUTLINE, "document")));
        var dispatcher = StoredEventHandling.dispatcher(
                registry,
                List.of(
                        new GitHubSubjectParser(),
                        new GitLabSubjectParser(),
                        new SlackSubjectParser(),
                        new OutlineSubjectParser()));
        return new WebhookIngestPipeline(
                verifiers, derivers, publisher, dispatcher, objectMapper, filters, budget, meters);
    }

    private static ProviderEventHandler handler(IntegrationKind kind, String eventType) {
        return new ProviderEventHandler() {
            @Override
            public EventTypeKey key() {
                return new EventTypeKey(kind, eventType);
            }

            @Override
            public void onMessage(ProviderEvent event) {
                throw new AssertionError("The receiver must not run the handler");
            }
        };
    }

    // Stubs

    private static void assertProblem(ResponseEntity<?> response, HttpStatus status, String detail) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody()).isInstanceOfSatisfying(ProblemDetail.class, problem -> {
            assertThat(problem.getStatus()).isEqualTo(status.value());
            assertThat(problem.getDetail()).isEqualTo(detail);
        });
    }

    private static WebhookSignatureVerifier stubVerifier(IntegrationKind kind, VerificationResult result) {
        return new WebhookSignatureVerifier() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public VerificationResult verify(WebhookRequest request) {
                return result;
            }
        };
    }

    private static SubjectKeyDeriver stubDeriver(IntegrationKind kind, String subject, String dedupId) {
        return new SubjectKeyDeriver() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public String deriveSubject(JsonNode payload, Map<String, String> headers) {
                return subject;
            }

            @Override
            public String deriveDedupKey(byte[] body, Map<String, String> headers) {
                return dedupId;
            }

            @Override
            public Map<String, String> storedHeaders(JsonNode payload) {
                return Map.of("From-Payload", payload.path("action").asString(""));
            }
        };
    }

    private static Map<String, String> headers(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Map<String, String>> headersCaptor() {
        return ArgumentCaptor.forClass(Map.class);
    }
}
