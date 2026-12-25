package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentConcurrentWriteAdvice;
import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentGatewayErrorFixtures;
import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentRunController;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayConnector;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayTestConfiguration;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunArgumentResolver;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxOwnerFixtures;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SourceCarrierSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.proxy.ProxyAccounting;
import de.tum.cit.aet.hephaestus.aimodels.proxy.SandboxModelProxy;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationControllerAdvice;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLlmConfig;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnProgress;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarter;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.TurnRunsAdapter;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.ObjectMapper;

/**
 * Every endpoint that the conversation loop calls, over real HTTP through the agent runtime's real gateway connector and
 * its real security chain, with a signed turn credential. A request without a body carries no {@code Content-Length},
 * as the host's {@code fetch} sends it. Agent jobs are off in the test context, so the gateway runs as a small
 * application of its own, wired from the test context's beans.
 */
class ConversationTurnGatewayIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String FIRST_QUESTION = "How should I pin the image?";

    /**
     * A sandbox binds to the address of its first call. Node resolves {@code localhost} to {@code ::1} and the JDK
     * client to {@code 127.0.0.1}, so a shared host name would make the Node runtime look like another sandbox.
     */
    private static final String GATEWAY = "http://127.0.0.1:";

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private ConversationTurnCompletion completion;

    @Autowired
    private MeterRegistry metrics;

    /** This test's signing key: the agent runtime, which signs attempt tokens, is off in the test context. */
    private static final AttemptSigningKey KEY = AttemptKeyFixtures.KEY;

    private final AttemptTokenIssuer issuer = new AttemptTokenIssuer(AttemptKeyFixtures.keyring(KEY));

    private final AttemptTokenVerifier verifier =
            new AttemptTokenVerifier(AttemptKeyFixtures.keyring(KEY), new SimpleMeterRegistry());

    /** One gateway serves every test of the class: a test has its own workspace, turn and sandbox. */
    private static @Nullable SharedGateway shared;

    /** What stands between the gateway and the provider; a test may replace it for its own call. */
    private static volatile ExchangeFilterFunction modelExchange = (request, next) -> next.exchange(request);

    private AgentSandboxes sandboxes;
    private AgentSandboxes.LiveSandbox sandbox;
    private final HttpClient http = HttpClient.newHttpClient();
    private int gatewayPort;
    private long developer;
    private Workspace workspace;
    private Conversation conversation;
    private ConversationTurn turn;

    private record SharedGateway(ConfigurableApplicationContext application, AgentSandboxes sandboxes) {}

    @BeforeEach
    void askThroughTheGateway() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User developerUser = persistUser("ask-gateway-" + suffix);
        workspace = createWorkspace(
                "ask-gateway-" + suffix, "Hephaestus Gateway", "ask-gateway-org", AccountType.ORG, developerUser);
        developer = accountId(developerUser);
        conversation = conversations.findOrCreateMain(workspace.getId(), developer);
        modelExchange = (request, next) -> next.exchange(request);
        var gateway = shared;
        if (gateway == null) {
            sandboxes = SandboxOwnerFixtures.owner(beans, issuer);
            gateway = new SharedGateway(newGateway(), sandboxes);
            shared = gateway;
        }
        sandboxes = gateway.sandboxes();
        startTurn(conversation, FIRST_QUESTION);
        gatewayPort = port(gateway.application());
    }

    private static int port(ConfigurableApplicationContext gateway) {
        return gateway.getBean(SandboxGatewayConnector.class).port();
    }

    private void startTurn(Conversation target, String question) {
        turn = ConversationTurnStarts.askAndStart(beans, metrics, workspace.getId(), target.getId(), question);
        sandbox = sandboxes.ensure(
                workspace.getId(), TurnRunsAdapter.subject(target.getId()), AgentSandboxKind.CONVERSATION);
    }

    private ConfigurableApplicationContext newGateway() throws Exception {
        var usage = beans.getBean(RunModelUsage.class);
        ConversationTurns served = ConversationTurnFixtures.turns(beans, sandboxes);
        ConversationTurnContexts contexts = ConversationTurnFixtures.contexts(beans);
        var controller = new ConversationTurnController(contexts, completion, served, usage);
        var sandboxController = new TurnContextController(
                contexts, served, ConversationTurnFixtures.folder(beans), beans.getBean(AgentRunAuthority.class));
        var transactions = beans.getBean(TransactionTemplate.class);
        var kind = new TurnSandboxRunKind(
                ConversationTurnStarts.admitting(beans, metrics),
                beans.getBean(TurnRunsAdapter.class),
                agentRuns,
                served,
                contexts,
                beans.getBean(ConversationTurnAccess.class),
                beans.getBean(ConversationTurnService.class),
                completion,
                beans.getBean(ObjectMapper.class),
                metrics);
        var runController = new AgentRunController(
                agentRuns, sandboxes, transactions, List.of(kind), mock(SourceCarrierSandboxes.class));
        var application = new SpringApplication(
                GatewayApplication.class,
                Class.forName("de.tum.cit.aet.hephaestus.aimodels.proxy.LlmProxySecurityConfig"));
        application.addInitializers(context -> {
            var factory = context.getBeanFactory();
            factory.registerSingleton("conversationTurnController", controller);
            factory.registerSingleton("conversationTurnSandboxController", sandboxController);
            factory.registerSingleton("agentRunController", runController);
            factory.registerSingleton("turnSandboxRunKind", kind);
            factory.registerSingleton("agentSandboxes", sandboxes);
            factory.registerSingleton("tracer", beans.getBean(Tracer.class));
            factory.registerSingleton("agentRunAuthority", beans.getBean(AgentRunAuthority.class));
            factory.registerSingleton("agentGatewayErrors", AgentGatewayErrorFixtures.errors());
            factory.registerSingleton("attemptCallOwners", SandboxModelProxy.owners(beans));
            factory.registerSingleton("agentRuns", agentRuns);
            factory.registerSingleton(
                    "llmProxyController",
                    SandboxModelProxy.controller(beans, (request, next) -> modelExchange.filter(request, next)));
            factory.registerSingleton("attemptTokenVerifier", verifier);

            factory.registerSingleton("proxyAccounting", mock(ProxyAccounting.class));
            // The server's shared buckets, which the gateway's rate limit draws from.
            factory.registerSingleton("bucketResolver", beans.getBean(BucketResolver.class));
            factory.registerSingleton("agentConcurrentWriteAdvice", new AgentConcurrentWriteAdvice());
            factory.registerSingleton("conversationControllerAdvice", new ConversationControllerAdvice());
            factory.registerSingleton("globalControllerAdvice", new GlobalControllerAdvice());
        });
        return application.run(
                "--server.port=0",
                "--server.shutdown=immediate",
                "--spring.main.banner-mode=off",
                "--spring.mvc.problemdetails.enabled=true",
                // The test profile turns agent jobs off; the gateway belongs to the agent runtime.
                "--" + RuntimeRole.AGENT_ENABLED_PROPERTY + "=true",
                "--hephaestus.sandbox.gateway.port=0");
    }

    @AfterAll
    static void stopTheGateway() {
        var gateway = shared;
        shared = null;
        if (gateway != null) gateway.application().close();
    }

    @Test
    void shouldRetryACutModelStreamOnAnotherServerAndAdmitAndChargeTheAnswerOnce() throws Exception {
        var mapper = beans.getBean(ObjectMapper.class);
        var jdbc = beans.getBean(JdbcTemplate.class);
        var lostServer = newGateway();
        var driver = new ProcessBuilder(
                        "node",
                        Path.of("src/test/resources/agent/turn-proxy-restart.ts")
                                .toString())
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        var reader = Executors.newVirtualThreadPerTaskExecutor();
        var output = driver.inputReader(StandardCharsets.UTF_8);
        try (var input = driver.outputWriter(StandardCharsets.UTF_8)) {
            var ready = mapper.readTree(nextEvent(output, reader));
            String upstream = ready.required("modelUrl").asString();
            admitModel(upstream);
            input.write(mapper.writeValueAsString(Map.of(
                    "first", GATEWAY + port(lostServer),
                    "second", GATEWAY + gatewayPort,
                    "runId", turn.getRunId(),
                    "epoch", turn.getAttempt(),
                    "token", credential())));
            input.newLine();
            input.flush();

            assertThat(mapper.readTree(nextEvent(output, reader))
                            .required("streaming")
                            .asBoolean())
                    .isTrue();
            // The cut happens only after the native runtime reported the first server's streamed text.
            assertThat(jdbc.queryForList(
                            "SELECT call_state FROM llm_usage_event WHERE workspace_id = ? AND run_id = ?",
                            String.class,
                            workspace.getId(),
                            turn.getRunId()))
                    .containsExactly("OPEN");
            lostServer.close();
            // The first server is gone, so the runtime needs no longer wait before it asks again.
            input.newLine();
            input.flush();

            assertThat(mapper.readTree(nextEvent(output, reader))
                            .required("recovered")
                            .asBoolean())
                    .isTrue();
            assertThat(driver.waitFor(1, TimeUnit.MINUTES)).isTrue();
            assertThat(driver.exitValue()).isZero();

            var calls = jdbc.queryForList(
                    "SELECT call_state, measurement_verification, cost_usd, input_tokens, output_tokens,"
                            + " unreported_calls, settle_after FROM llm_usage_event"
                            + " WHERE workspace_id = ? AND run_id = ? ORDER BY started_at, id",
                    workspace.getId(),
                    turn.getRunId());
            assertThat(calls).hasSize(2);
            assertThat(calls).allSatisfy(call -> {
                assertThat(call.get("call_state")).isNotEqualTo("OPEN");
                // Run-bound calls settle when the run ends; settle_after belongs to runless callers.
                assertThat(call.get("settle_after")).isNull();
            });
            assertThat(calls.getFirst().get("measurement_verification")).isEqualTo("UNVERIFIABLE");
            assertThat(calls.getFirst().get("unreported_calls")).isEqualTo(1);
            assertThat(calls.getFirst().get("cost_usd")).isNull();
            assertThat(calls.getLast())
                    .containsEntry("call_state", "ENDED")
                    .containsEntry("measurement_verification", "VERIFIED")
                    .containsEntry("input_tokens", 13L)
                    .containsEntry("output_tokens", 7L);
            assertThat((BigDecimal) calls.getLast().get("cost_usd")).isEqualByComparingTo("0.000130");
            var stored = beans.getBean(ConversationTurnRepository.class)
                    .findByIdAndWorkspaceId(turn.getId(), workspace.getId())
                    .orElseThrow();
            assertThat(stored.getStatus()).isEqualTo(ConversationTurn.Status.DONE);
            var answers = beans.getBean(ConversationEntryRepository.class)
                    .findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                            workspace.getId(), turn.getId(), ConversationEntry.Kind.ANSWER);
            assertThat(answers)
                    .extracting(ConversationEntry::getText)
                    .containsExactly("Here is the whole answer. " + "More of it. ".repeat(20));
        } finally {
            lostServer.close();
            if (driver.isAlive()) driver.destroyForcibly();
            reader.shutdownNow();
            output.close();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRefuseAPreparedPromptWhenRemovalOvertakesItsTransport(boolean usageFallback) throws Exception {
        try (var upstream = new MockWebServer()) {
            upstream.start();
            if (usageFallback) {
                upstream.enqueue(new MockResponse.Builder()
                        .code(400)
                        .addHeader("Content-Type", "application/json")
                        .body("{\"error\":\"stream_options is unsupported\"}")
                        .build());
            }
            upstream.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"choices\":[]}")
                    .build());
            admitModel(upstream.url("/v1").toString());

            var prepared = new CountDownLatch(1);
            var resume = Sinks.<Boolean>one();
            var number = new AtomicInteger();
            int expectedSent = usageFallback ? 1 : 0;
            modelExchange = (request, next) -> {
                if (number.getAndIncrement() != expectedSent) return next.exchange(request);
                prepared.countDown();
                var exchange = resume.asMono().flatMap(ignored -> next.exchange(request));
                // On the reused connection, the close can reach the exchange before the body error.
                return usageFallback ? exchange.onErrorMap(ignored -> new IOException("Connection closed")) : exchange;
            };
            var request = HttpRequest.newBuilder(URI.create(GATEWAY + gatewayPort + "/internal/llm/chat/completions"))
                    .header("Authorization", "Bearer " + credential())
                    .header("Content-Type", "application/json")
                    .header(
                            SandboxRunArgumentResolver.RUN_HEADER,
                            turn.getRunId().toString())
                    .header(SandboxRunArgumentResolver.EPOCH_HEADER, Integer.toString(turn.getAttempt()))
                    .POST(HttpRequest.BodyPublishers.ofString("""
                            {"model":"restart-model","stream":true,"messages":[{"role":"user","content":"Private question"}]}
                            """))
                    .build();
            var call = http.sendAsync(request, HttpResponse.BodyHandlers.discarding());
            try {
                assertThat(prepared.await(15, TimeUnit.SECONDS)).isTrue();
                if (usageFallback) {
                    var first = Objects.requireNonNull(upstream.takeRequest(2, TimeUnit.SECONDS));
                    assertThat(Objects.requireNonNull(first.getBody()).utf8()).contains("stream_options");
                }
                var question =
                        beans.getBean(ConversationEntryRepository.class).findStimulus(workspace.getId(), turn.getId());
                beans.getBean(ConversationEntryService.class).deleteMessage(workspace.getId(), question.getId());
            } finally {
                resume.tryEmitValue(true);
            }

            assertThat(call.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(409);
            assertThat(upstream.getRequestCount()).isEqualTo(expectedSent);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepRemovedAnchorTextOutOfTheNextModelRequest(boolean inThread) throws Exception {
        var entries = beans.getBean(ConversationEntryRepository.class);
        long workspaceId = workspace.getId();
        var source = entries.findStimulus(workspaceId, turn.getId());
        var ended = http.send(
                turnRequest("end")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                contract("end.request.json").replace("Pin it by digest.", FIRST_QUESTION)))
                        .build(),
                HttpResponse.BodyHandlers.discarding());
        assertThat(ended.statusCode()).isEqualTo(204);
        var copy = entries.findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        workspaceId, turn.getId(), ConversationEntry.Kind.ANSWER)
                .getLast();
        assertThat(copy.getText()).isEqualTo(FIRST_QUESTION);
        var thread = conversations.openThread(workspaceId, copy.getId());
        conversations.openThread(workspaceId, source.getId());

        startTurn(conversation, "What threads are open?");
        var before = http.send(turnRequest("context").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(before.statusCode()).isEqualTo(200);
        var mapper = beans.getBean(ObjectMapper.class);
        assertThat(mapper.readTree(before.body()).path("situation").asString()).contains(FIRST_QUESTION);
        var attemptBasis = Objects.requireNonNull(beans.getBean(ConversationTurnRepository.class)
                .findByIdAndWorkspaceId(turn.getId(), workspaceId)
                .orElseThrow()
                .getBasisId());
        assertThat(beans.getBean(JdbcTemplate.class)
                        .queryForList(
                                "SELECT source_id FROM basis_edge WHERE workspace_id = ? AND basis_id = ?",
                                UUID.class,
                                workspaceId,
                                attemptBasis))
                .contains(source.getId(), copy.getId());

        beans.getBean(ConversationEntryService.class).deleteMessage(workspaceId, source.getId());
        assertThat(entries.findByIdAndWorkspaceId(copy.getId(), workspaceId)
                        .orElseThrow()
                        .isRedacted())
                .isFalse();
        startTurn(inThread ? thread : conversation, "What should I check next?");
        try (var upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "text/event-stream")
                    .body("""
                            data: {"id":"answer","object":"chat.completion.chunk","created":1,"model":"restart-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Check the image manifest."},"finish_reason":"stop"}]}

                            data: [DONE]

                            """)
                    .build());
            admitModel(upstream.url("/v1").toString());

            var search = http.send(
                    turnRequest("search")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"query\":\"pin\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(search.statusCode()).isEqualTo(200);
            assertThat(search.body())
                    .doesNotContain(FIRST_QUESTION, copy.getId().toString());

            runTurnWithProvider();
            var request = Objects.requireNonNull(upstream.takeRequest(5, TimeUnit.SECONDS));
            assertThat(Objects.requireNonNull(request.getBody()).utf8())
                    .contains("What should I check next?")
                    .doesNotContain(FIRST_QUESTION)
                    .contains(
                            inThread
                                    ? "(its words are not available)"
                                    : "- On a message whose words are not available:");
        }
    }

    private void runTurnWithProvider() throws Exception {
        var mapper = beans.getBean(ObjectMapper.class);
        var driver = new ProcessBuilder("node", "src/test/resources/agent/turn-gateway.ts")
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        try (var input = driver.outputWriter(StandardCharsets.UTF_8)) {
            input.write(mapper.writeValueAsString(Map.of(
                    "url", GATEWAY + gatewayPort,
                    "runId", turn.getRunId(),
                    "epoch", turn.getAttempt(),
                    "token", credential())));
            input.newLine();
            input.flush();
            assertThat(driver.waitFor(1, TimeUnit.MINUTES)).isTrue();
            assertThat(driver.exitValue()).isZero();
        } finally {
            if (driver.isAlive()) driver.destroyForcibly();
        }
    }

    private static String nextEvent(BufferedReader output, ExecutorService reader) throws Exception {
        return Objects.requireNonNull(reader.submit(output::readLine).get(1, TimeUnit.MINUTES), "The runtime exited");
    }

    private void admitModel(String upstream) {
        String slug = "restart-" + UUID.randomUUID();
        var connection = LlmCatalogTestFixtures.connection(slug);
        connection.setBaseUrl(upstream);
        connection = beans.getBean(LlmConnectionRepository.class).saveAndFlush(connection);
        var model = beans.getBean(LlmModelRepository.class)
                .saveAndFlush(LlmCatalogTestFixtures.model(connection, slug, "restart-model"));
        var defaults = LlmCatalogTestFixtures.admittedConversationConfig();
        var llm = new ConversationLlmConfig(
                "openai-completions",
                upstream,
                "restart-model",
                128_000,
                256,
                null,
                UsageFundingSource.INSTANCE,
                connection.getId(),
                model.getId(),
                workspace.getId(),
                defaults.price(),
                defaults.timeoutSeconds());
        beans.getBean(ConversationTurnService.class)
                .admit(
                        workspace.getId(),
                        turn.getId(),
                        turn.getAttempt(),
                        turn.getRunId(),
                        ConversationTurnStarter.admission(llm).toJson());
    }

    /** Each host endpoint, the body the host sends ({@code null} for none), and the status the gateway answers. */
    static Stream<Arguments> hostEndpoints() {
        return Stream.of(
                Arguments.of("GET", "context", null, 200),
                Arguments.of("POST", "partial", "partial.request.json", 204),
                Arguments.of("POST", "search", "search.request.json", 200),
                // The controller answers: the result, problem or feedback is unknown, so Hephaestus may not show it.
                Arguments.of("POST", "link-result", "{\"resultId\":\"" + UUID.randomUUID() + "\"}", 422),
                Arguments.of("POST", "link-problem", "link-problem.request.json", 422),
                Arguments.of("POST", "show-feedback", "show-feedback.request.json", 422),
                // A refusal of the context folder is an answer the model reads, not an HTTP error.
                Arguments.of("POST", "sandbox/load", "sandbox-load.request.json", 200),
                Arguments.of("POST", "lease", "{}", 200),
                Arguments.of("POST", "end", "end.request.json", 204));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("hostEndpoints")
    void shouldReachTheTurnEndpointWhenTheHostCallsItThroughTheGateway(
            String method, String endpoint, String body, int status) throws Exception {
        HttpRequest.Builder request = turnRequest(endpoint);
        if (body == null) {
            // Like the host's fetch: no body and no Content-Length.
            request.GET();
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body.startsWith("{") ? body : contract(body)));
        }

        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
    }

    static Stream<Arguments> turnWriteEndpoints() {
        return hostEndpoints().filter(arguments -> arguments.get()[2] != null).map(arguments -> {
            var endpoint = arguments.get();
            return Arguments.of(endpoint[0], endpoint[1], endpoint[2]);
        });
    }

    @ParameterizedTest(name = "refuses stale epoch: {0} {1}")
    @MethodSource("turnWriteEndpoints")
    void shouldRefuseEveryTurnWriteOfAnEarlierEpoch(String method, String endpoint, String body) throws Exception {
        var request = turnRequest(endpoint)
                .setHeader(SandboxRunArgumentResolver.EPOCH_HEADER, Integer.toString(turn.getAttempt() + 1))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body.startsWith("{") ? body : contract(body)))
                .build();
        assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(409);
        assertThat(beans.getBean(ConversationTurnRepository.class)
                        .findById(turn.getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
    }

    @Test
    void shouldRefuseAnotherSubjectsTokenAndLeaveTheTurnRunning() throws Exception {
        var other =
                sandboxes.ensure(workspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        String token = issuer.issueForSandbox(
                other.id(),
                other.workspaceId(),
                other.subjectKey(),
                Instant.now().plusSeconds(300));
        var request = turnRequest("partial")
                .setHeader("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(contract("partial.request.json")))
                .build();
        assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(404);
        assertThat(beans.getBean(ConversationTurnRepository.class)
                        .findById(turn.getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
    }

    @Test
    void shouldRefuseTurnWritesAfterTheirSandboxWasRevoked() throws Exception {
        String token = credential();
        sandboxes.release(workspace.getId(), sandbox.subjectKey());
        var request = turnRequest("partial")
                .setHeader("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(contract("partial.request.json")))
                .build();
        assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(401);
        assertThat(sandboxes.hasLive(workspace.getId(), sandbox.subjectKey())).isFalse();
        assertThat(beans.getBean(ConversationTurnRepository.class)
                        .findById(turn.getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
    }

    @Test
    void shouldRefusePartialWritesAfterTheTurnEnded() throws Exception {
        var end = turnRequest("end")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"outcome\":\"FAILED\",\"entries\":[],\"reason\":\"ERROR\",\"detail\":\"host_error\"}"))
                .build();
        assertThat(http.send(end, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(204);
        var request = turnRequest("partial")
                .POST(HttpRequest.BodyPublishers.ofString(contract("partial.request.json")))
                .build();
        assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(409);
        assertThat(beans.getBean(ConversationTurnRepository.class)
                        .findById(turn.getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ConversationTurn.Status.FAILED);
    }

    @Test
    void shouldBoundThePartialBodyBeforeReadingItsJson() throws Exception {
        var request = turnRequest("partial")
                .POST(HttpRequest.BodyPublishers.ofString("x".repeat(ConversationTurnProgress.MAX_UPDATE_BYTES + 1)))
                .build();
        assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(413);
        assertThat(beans.getBean(ConversationTurnRepository.class)
                        .findById(turn.getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
    }

    @Test
    void shouldRefuseABodyThatDeclaresNoLengthWhenTheHostStreamsIt() throws Exception {
        byte[] body = contract("end.request.json").getBytes(StandardCharsets.UTF_8);
        HttpRequest request = turnRequest("end")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)))
                .build();

        assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(411);
    }

    @Test
    void shouldRefuseTheTurnCredentialWhenItCallsAReviewRuntimeEndpoint() throws Exception {
        for (String path : new String[] {"", "/workspace"}) {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(GATEWAY + gatewayPort + "/internal/llm/runtime/" + turn.getId() + path))
                    .header("Authorization", "Bearer " + credential())
                    .GET()
                    .build();

            assertThat(http.send(request, HttpResponse.BodyHandlers.discarding())
                            .statusCode())
                    .as(path)
                    .isEqualTo(401);
        }
    }

    @Test
    void shouldReadAnItemThroughItsOwningSourceAndRefusePathsOutsideTheContext() throws Exception {
        String resource = "inputs/context/delivered_feedback/" + UUID.randomUUID() + ".json";
        var item = http.send(
                turnRequest("sandbox/document")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"path\":\"" + resource + "\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(item.statusCode()).isEqualTo(200);
        assertThat(beans.getBean(ObjectMapper.class)
                        .readTree(item.body())
                        .path("status")
                        .asString())
                .isEqualTo("NOT_FOUND");

        var outside = http.send(
                turnRequest("sandbox/document")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"path\":\"/etc/passwd\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(outside.statusCode()).isEqualTo(404);
    }

    private HttpRequest.Builder turnRequest(String endpoint) {
        String path = endpoint.equals("context") || endpoint.equals("lease") ? endpoint : "turn/" + endpoint;
        return HttpRequest.newBuilder(
                        URI.create(GATEWAY + gatewayPort + "/internal/agent/runs/" + turn.getRunId() + "/" + path))
                .header("Authorization", "Bearer " + credential())
                .header("Content-Type", "application/json")
                .header(SandboxRunArgumentResolver.RUN_HEADER, turn.getRunId().toString())
                .header(SandboxRunArgumentResolver.EPOCH_HEADER, Integer.toString(turn.getAttempt()));
    }

    private String credential() {
        return issuer.issueForSandbox(
                sandbox.id(),
                sandbox.workspaceId(),
                sandbox.subjectKey(),
                Instant.now().plusSeconds(300));
    }

    private HttpResponse<String> pullAssignment(String credential) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create(GATEWAY + gatewayPort + "/internal/llm/turn-assignments"))
                        .header("Authorization", "Bearer " + credential)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void shouldHideTheRetiredAssignmentPullForEveryCredential() throws Exception {
        assertThat(pullAssignment("retired-loop-secret").statusCode()).isEqualTo(404);
        assertThat(pullAssignment(credential()).statusCode()).isEqualTo(404);
    }

    private static String contract(String name) throws IOException {
        return new ClassPathResource("agent/conversation-turn-contract/" + name)
                .getContentAsString(StandardCharsets.UTF_8);
    }

    /** Not a configuration class, so the test context does not load it as its own. */
    @ImportAutoConfiguration({
        TomcatServletWebServerAutoConfiguration.class,
        DispatcherServletAutoConfiguration.class,
        WebMvcAutoConfiguration.class,
        JacksonAutoConfiguration.class,
        HttpMessageConvertersAutoConfiguration.class,
        ValidationAutoConfiguration.class,
        SecurityAutoConfiguration.class,
        ServletWebSecurityAutoConfiguration.class,
        SecurityFilterAutoConfiguration.class
    })
    @Import(SandboxGatewayTestConfiguration.class)
    static class GatewayApplication implements WebMvcConfigurer {
        private final AgentRuns runs;
        private final AgentRunAuthority authority;
        private final Tracer tracer;

        GatewayApplication(AgentRuns runs, AgentRunAuthority authority, Tracer tracer) {
            this.runs = runs;
            this.authority = authority;
            this.tracer = tracer;
        }

        @Override
        public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
            resolvers.add(new SandboxRunArgumentResolver(runs, authority, tracer));
        }
    }
}
