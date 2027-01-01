package de.tum.cit.aet.hephaestus.context.sync.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxMetricNames;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Unread;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceControllerAdvice;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
import org.mockito.Mock;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

/**
 * Unit tests for {@link WebhookIngestPipeline}. Drives the verify → read → publish
 * path with mock verifiers so we can assert what hits provider inbox.
 *
 * <p>The tests are deliberately independent of the production GitHub/GitLab verifier
 * implementations — they validate the PIPELINE wiring, not the per-kind crypto.
 * The crypto adapters are covered in their own test classes.
 */
@Tag("unit")
@ExtendWith(OutputCaptureExtension.class)
class WebhookIngestPipelineTest extends BaseUnitTest {

    /** The address of a request that {@code MockMvc} sends. */
    private static final OrganizationContext ORGANIZATION = new OrganizationContext(1, "localhost", true);

    @Mock
    private ProviderEventReceiver publisher;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB", "SLACK", "OUTLINE"})
    @DisplayName(
            "a large delivery with a valid signature gets 503 when its parse does not fit, and nothing is published")
    void refusesALargeDeliveryThatDoesNotFitAfterItsSignature(IntegrationKind kind) {
        WebhookInFlightBudget budget = new WebhookInFlightBudget(1024, 1024, Duration.ofMillis(1));
        MeterRegistry meters = new SimpleMeterRegistry();
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(kind, verified("github.acme.repo.push", "github-DEADBEEF"))), budget, meters);
        byte[] large = new byte[(int) WebhookInFlightBudget.SMALL_BODY_BYTES + 1];

        try (WebhookInFlightBudget.Holding held = budget.forPublishing()) {
            assertThat(held.add(1024)).isTrue();

            ResponseEntity<?> refused = handle(pipeline, kind, large, headers("X-GitHub-Event", "push"));

            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(refused.getHeaders().getFirst("Retry-After")).isEqualTo("30");
        }
        verify(publisher, never()).receive(any(), any(), any(), any());
        assertThat(meters.get(InboxMetricNames.WEBHOOK_REJECTED)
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
                List.of(stubVerifier(IntegrationKind.GITHUB, verified("github.acme.repo.push", "github-DEADBEEF"))),
                budget,
                new SimpleMeterRegistry());

        try (WebhookInFlightBudget.Holding held = budget.forPublishing()) {
            assertThat(held.add(1024)).isTrue();

            ResponseEntity<?> accepted = handle(
                    pipeline,
                    IntegrationKind.GITHUB,
                    "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8),
                    headers("X-GitHub-Event", "push"));

            assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        }
    }

    @Test
    @DisplayName("verified webhook is published to the inbox with kind-derived subject + dedup-id")
    void publishesOnVerified() {
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, verified("github.acme.repo.push", "github-DEADBEEF"))));

        Map<String, String> headers = headers("X-GitHub-Event", "push", "X-GitHub-Delivery", "DEADBEEF");
        ResponseEntity<?> resp = handle(
                pipeline, IntegrationKind.GITHUB, "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8), headers);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(resp.getBody()).isEqualTo(Map.of("status", "ok"));
        // What the adapter read from the signed payload, and no header of the request.
        verify(publisher)
                .receive(
                        eq(IntegrationKind.GITHUB),
                        eq(new VerifiedEvent("github.acme.repo.push", null, false, List.of("action:opened"))),
                        eq("github-DEADBEEF"),
                        eq("{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void invalidSignatureBlocksPublishAndIsCounted() {
        MeterRegistry meters = new SimpleMeterRegistry();
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.Invalid("signature-mismatch"))),
                new WebhookInFlightBudget(1024, 1024, Duration.ofMillis(1)),
                meters);
        assertThat(unverified(meters)).as("exported before the first refusal").isZero();

        ResponseEntity<?> resp =
                handle(pipeline, IntegrationKind.GITHUB, "{}".getBytes(StandardCharsets.UTF_8), headers());

        assertProblem(resp, HttpStatus.UNAUTHORIZED, "invalid");
        verify(publisher, never()).receive(any(), any(), any(), any());
        assertThat(unverified(meters)).isEqualTo(1);
    }

    /** The alert reads the reason {@code unverified}. After an upgrade nobody has to act on such a webhook. */
    @Test
    void shouldCountTheWebhookOfAnEarlierVersionApartFromAWrongSecret() {
        MeterRegistry meters = new SimpleMeterRegistry();
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, new VerificationResult.EarlierVersion())),
                new WebhookInFlightBudget(1024, 1024, Duration.ofMillis(1)),
                meters);

        ResponseEntity<?> resp =
                handle(pipeline, IntegrationKind.GITHUB, "{}".getBytes(StandardCharsets.UTF_8), headers());

        assertProblem(resp, HttpStatus.UNAUTHORIZED, "invalid");
        verify(publisher, never()).receive(any(), any(), any(), any());
        assertThat(unverified(meters)).isZero();
        assertThat(rejected(meters, "earlier-version")).isEqualTo(1);
    }

    private static double unverified(MeterRegistry meters) {
        return rejected(meters, "unverified");
    }

    private static double rejected(MeterRegistry meters, String reason) {
        return meters.get(InboxMetricNames.WEBHOOK_REJECTED)
                .tags("provider", "github", "reason", reason)
                .counter()
                .count();
    }

    /** Figma sends no events today. No shared code names it here, so its adapter alone opens the address. */
    @ParameterizedTest
    @ValueSource(strings = {"figma", "FIGMA", "Figma"})
    void shouldHandTheWholeRequestToTheCheckOfTheProviderThatTheAddressNames(String name) throws Exception {
        var seen = new ArrayList<WebhookRequest>();
        var pipeline = pipeline(List.of(verifier(IntegrationKind.FIGMA, request -> {
            seen.add(request);
            return new VerificationResult.MissingSignature();
        })));

        deliver(
                pipeline,
                post(URI.create("/webhooks/" + name + "/hooks/7?token=a%20b"))
                        .header("X-Proof", "signed")
                        .content("{}"));
        deliver(pipeline, post("/webhooks/" + name).content("{}"));

        assertThat(seen).hasSize(2);
        assertThat(seen.getFirst().path()).isEqualTo("/hooks/7");
        assertThat(seen.getFirst().query()).isEqualTo("token=a%20b");
        assertThat(seen.getFirst().headers()).containsEntry("X-Proof", "signed");
        assertThat(seen.getFirst().body()).isEqualTo("{}".getBytes(StandardCharsets.UTF_8));
        assertThat(seen.getLast().path()).isEmpty();
        assertThat(seen.getLast().query()).isNull();
    }

    /** The answer tells nobody which providers this server has, which routes exist, or what a signature lacks. */
    @Test
    void shouldGiveOneAnswerToEachRefusedDelivery() throws Exception {
        var answers = new LinkedHashSet<String>();
        for (var result : List.of(
                new VerificationResult.Invalid("signature-mismatch"),
                new VerificationResult.EarlierVersion(),
                new VerificationResult.MissingSignature(),
                new VerificationResult.StaleTimestamp(900L))) {
            answers.add(deliver(pipeline(List.of(stubVerifier(IntegrationKind.GITHUB, result))), refused()));
        }
        answers.add(deliver(pipeline(List.of(stubVerifier(IntegrationKind.SLACK, verified("s", "d")))), refused()));

        assertThat(answers)
                .singleElement(STRING)
                .startsWith("401 application/problem+json ")
                .contains("\"detail\":\"invalid\"");
        verify(publisher, never()).receive(any(), any(), any(), any());
    }

    private static MockHttpServletRequestBuilder refused() {
        return post("/webhooks/github").content("{}");
    }

    private static String deliver(WebhookIngestPipeline pipeline, MockHttpServletRequestBuilder delivery)
            throws Exception {
        var response = MockMvcBuilders.standaloneSetup(new WebhookController(pipeline))
                .build()
                .perform(delivery)
                .andReturn()
                .getResponse();
        return response.getStatus() + " " + response.getContentType() + " " + response.getContentAsString();
    }

    @Test
    void shouldAnswer503AndNameTheCauseWhenTheInboxCannotStore(CapturedOutput output) {
        WebhookIngestPipeline pipeline =
                pipeline(List.of(stubVerifier(IntegrationKind.GITHUB, verified("github.foo.bar.push", "github-uuid"))));
        doThrow(new CannotGetJdbcConnectionException("database down"))
                .when(publisher)
                .receive(any(), any(), any(), any());

        ResponseEntity<?> resp =
                handle(pipeline, IntegrationKind.GITHUB, "{}".getBytes(StandardCharsets.UTF_8), headers());

        assertProblem(resp, HttpStatus.SERVICE_UNAVAILABLE, "store-failed");
        assertThat(output.getAll()).contains("cause=org.springframework.jdbc.CannotGetJdbcConnectionException");
    }

    @Test
    void shouldCountAnEventThatNothingReadsAndTellTheProviderThatItIsDropped() {
        MeterRegistry meters = new SimpleMeterRegistry();
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, verified("github.foo.bar.star", "github-uuid"))),
                WebhookInFlightBudget.forHeap(Runtime.getRuntime().maxMemory()),
                meters);
        when(publisher.receive(any(), any(), any(), any())).thenReturn(new Unread("star"));

        var response = handle(pipeline, IntegrationKind.GITHUB, "{}".getBytes(StandardCharsets.UTF_8), headers());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(response.getBody()).isEqualTo(Map.of("status", "dropped"));
        assertThat(meters.get(WebhookMetricNames.UNHANDLED)
                        .tags("provider", "github", "event_type", "star")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(meters.find(WebhookMetricNames.PUBLISH).counter()).isNull();
    }

    @Test
    void invalidJsonBlocksPublish() {
        WebhookIngestPipeline pipeline = pipeline(List.of(stubVerifier(IntegrationKind.GITHUB, verified("s", "d"))));

        ResponseEntity<?> resp =
                handle(pipeline, IntegrationKind.GITHUB, "not json".getBytes(StandardCharsets.UTF_8), headers());

        assertProblem(resp, HttpStatus.BAD_REQUEST, "invalid-json");
        verify(publisher, never()).receive(any(), any(), any(), any());
    }

    @ParameterizedTest
    @MethodSource("payloadsThatCannotBeStoredAsUtf8Text")
    void shouldRejectPayloadsThatCannotBeReadAsPostgresUtf8Text(byte[] body) {
        MeterRegistry meters = new SimpleMeterRegistry();
        WebhookIngestPipeline pipeline = pipeline(
                List.of(stubVerifier(IntegrationKind.GITHUB, verified("github.foo.bar.push", "github-uuid"))),
                WebhookInFlightBudget.forHeap(Runtime.getRuntime().maxMemory()),
                meters);

        var response = handle(pipeline, IntegrationKind.GITHUB, body, headers());

        assertProblem(response, HttpStatus.BAD_REQUEST, "invalid-json");
        assertThat(meters.get(InboxMetricNames.WEBHOOK_REJECTED)
                        .tags("provider", "github", "reason", "invalid-json")
                        .counter()
                        .count())
                .isEqualTo(1);
        verify(publisher, never()).receive(any(), any(), any(), any());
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
        WebhookIngestPipeline pipeline =
                pipeline(List.of(stubVerifier(IntegrationKind.GITHUB, verified("github.foo.bar.push", "github-uuid"))));
        byte[] body = "{\"message\":\"Grüße 🌍 \\\\u0000\"}".getBytes(StandardCharsets.UTF_8);

        var response = handle(pipeline, IntegrationKind.GITHUB, body, headers());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        verify(publisher).receive(any(), any(), any(), eq(body));
    }

    @Test
    void respondImmediatelyShortCircuits() {
        byte[] echoBody = "challenge-ack".getBytes(StandardCharsets.UTF_8);
        WebhookIngestPipeline pipeline = pipeline(List.of(stubVerifier(
                IntegrationKind.SLACK,
                new VerificationResult.RespondImmediately(200, "text/plain", echoBody, Map.of("X-Challenge", "ack")))));

        ResponseEntity<?> resp =
                handle(pipeline, IntegrationKind.SLACK, "{}".getBytes(StandardCharsets.UTF_8), headers());

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.TEXT_PLAIN);
        assertThat(resp.getHeaders().getFirst("X-Challenge")).isEqualTo("ack");
        assertThat(resp.getBody()).isEqualTo(echoBody);
        verify(publisher, never()).receive(any(), any(), any(), any());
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
        assertThat(meters.get(InboxMetricNames.WEBHOOK_REJECTED)
                        .tags("provider", "slack", "reason", "unverified")
                        .counter()
                        .count())
                .as("a fault of the server is not a refused signature")
                .isZero();
        verify(publisher, never()).receive(any(), any(), any(), any());
    }

    private static Stream<Function<String, RuntimeException>> verifierFaults() {
        return Stream.of(
                IllegalArgumentException::new,
                IllegalStateException::new,
                NullPointerException::new,
                body -> new IllegalStateException("HmacSHA256 unavailable", new IOException(body)));
    }

    @Test
    void shouldReturnSafeDetailWhenRequestBodyCannotBeRead() throws IOException {
        WebhookIngestPipeline pipeline = pipeline(List.of(stubVerifier(IntegrationKind.GITHUB, verified("s", "d"))));
        WebhookController controller = new WebhookController(pipeline);
        HttpServletRequest request = mock(HttpServletRequest.class);
        doThrow(new IOException("private request data")).when(request).getInputStream();

        ResponseEntity<?> response = controller.ingest("github", "", request);

        assertProblem(response, HttpStatus.BAD_REQUEST, "could not read body");
        verify(publisher, never()).receive(any(), any(), any(), any());
    }

    /** The body of a click in Slack is a form, no handler of the queue reads it, and Slack wants 200. */
    @Test
    void shouldReceiveTheContentThatTheAdapterReadAndGiveTheAnswerThatTheProviderNeeds() {
        String subject = "slack.T1.workspace.block_actions";
        byte[] content = "{\"action\":\"withdraw\"}".getBytes(StandardCharsets.UTF_8);
        var event = new VerifiedEvent(subject, null, false, true, List.of());
        var pipeline = pipeline(List.of(stubVerifier(
                IntegrationKind.SLACK,
                new VerificationResult.Verified(() -> "click", payload -> event, () -> content, true))));
        byte[] form = "payload=x".getBytes(StandardCharsets.UTF_8);

        when(publisher.receive(IntegrationKind.SLACK, event, "click", content))
                .thenReturn(new Unread("block_actions"), new Stored(1));

        var unread = handle(pipeline, IntegrationKind.SLACK, form, headers());
        var received = handle(pipeline, IntegrationKind.SLACK, form, headers());

        for (var answer : List.of(unread, received)) {
            assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(answer.getBody()).isNull();
        }
    }

    @Test
    void shouldReadTheOrganizationOnlyAfterTheSignatureAndStoreNothingAtAnUnknownAddress() {
        var organizations = GaugeFixtures.organizations(ORGANIZATION);
        when(publisher.supports(any())).thenReturn(true);
        var request = new WebhookRequest("", null, "{}".getBytes(StandardCharsets.UTF_8), headers());
        var forged = ingest(organizations, new VerificationResult.Invalid("signature"));
        var signed = ingest(organizations, verified("gitlab.a.b.push", "d"));

        assertProblem(
                forged.handle(IntegrationKind.GITLAB, request, ORGANIZATION.host()),
                HttpStatus.UNAUTHORIZED,
                "invalid");
        verifyNoInteractions(organizations);

        assertProblem(signed.handle(IntegrationKind.GITLAB, request, "other.test"), HttpStatus.UNAUTHORIZED, "invalid");
        verify(publisher, never()).receive(any(), any(), any(), any());

        when(publisher.receive(any(), any(), any(), any())).thenAnswer(call -> {
            assertThat(OrganizationContext.current()).contains(ORGANIZATION);
            return new Stored(1);
        });
        assertThat(signed.handle(IntegrationKind.GITLAB, request, ORGANIZATION.host())
                        .getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
    }

    private WebhookIngestPipeline ingest(OrganizationJobs organizations, VerificationResult result) {
        return new WebhookIngestPipeline(
                List.of(stubVerifier(IntegrationKind.GITLAB, result)),
                publisher,
                objectMapper,
                WebhookInFlightBudget.forHeap(Runtime.getRuntime().maxMemory()),
                new SimpleMeterRegistry(),
                organizations);
    }

    @Test
    void duplicateVerifierRejected() {
        assertThatThrownBy(() -> pipeline(List.of(
                        stubVerifier(IntegrationKind.GITHUB, verified("s", "d")),
                        stubVerifier(IntegrationKind.GITHUB, verified("s", "d")))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate WebhookSignatureVerifier");
    }

    @Test
    void shouldNotStartWhenTheInboxCannotReadTheEventsOfAProviderThatDelivers() {
        when(publisher.supports(any())).thenAnswer(call -> IntegrationKind.SLACK.equals(call.getArgument(0)));
        List<WebhookSignatureVerifier> verifiers = Stream.of(
                        IntegrationKind.OUTLINE, IntegrationKind.SLACK, IntegrationKind.GITHUB)
                .map(kind -> stubVerifier(kind, verified("s", "d")))
                .toList();

        assertThatThrownBy(() -> new WebhookIngestPipeline(
                        verifiers,
                        publisher,
                        objectMapper,
                        WebhookInFlightBudget.forHeap(Runtime.getRuntime().maxMemory()),
                        new SimpleMeterRegistry(),
                        GaugeFixtures.organizations()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContainingAll("SubjectParser", "GITHUB", "OUTLINE")
                .hasMessageNotContaining("SLACK");
    }

    /** A delivery at the provider's general address. */
    private static ResponseEntity<?> handle(
            WebhookIngestPipeline pipeline, IntegrationKind kind, byte[] body, Map<String, String> headers) {
        return pipeline.handle(kind, new WebhookRequest("", null, body, headers), ORGANIZATION.host());
    }

    private WebhookIngestPipeline pipeline(List<WebhookSignatureVerifier> verifiers) {
        return pipeline(
                verifiers, WebhookInFlightBudget.forHeap(Runtime.getRuntime().maxMemory()), new SimpleMeterRegistry());
    }

    private WebhookIngestPipeline pipeline(
            List<WebhookSignatureVerifier> verifiers, WebhookInFlightBudget budget, MeterRegistry meters) {
        lenient().when(publisher.receive(any(), any(), any(), any())).thenReturn(new Stored(1));
        lenient().when(publisher.supports(any())).thenReturn(true);
        return new WebhookIngestPipeline(
                verifiers, publisher, objectMapper, budget, meters, GaugeFixtures.organizations(ORGANIZATION));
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
        return verifier(kind, request -> result);
    }

    private static WebhookSignatureVerifier verifier(
            IntegrationKind kind, Function<WebhookRequest, VerificationResult> check) {
        return new WebhookSignatureVerifier() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public VerificationResult verify(WebhookRequest request) {
                return check.apply(request);
            }
        };
    }

    private static VerificationResult.Verified verified(String subject, String deliveryKey) {
        return new VerificationResult.Verified(
                () -> deliveryKey,
                payload -> new VerifiedEvent(
                        subject,
                        null,
                        false,
                        List.of("action:" + payload.path("action").asString(""))));
    }

    private static Map<String, String> headers(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }
}
