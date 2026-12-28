package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentNextController;
import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentRunController;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayConnector;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayTestConfiguration;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunArgumentResolver;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.gateway.testing.AgentNextWaitsFixtures;
import de.tum.cit.aet.hephaestus.agentruns.gateway.testing.AgentReviewDrainFixtures;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.aimodels.proxy.ProxyAccounting;
import de.tum.cit.aet.hephaestus.aimodels.proxy.SandboxModelProxy;
import de.tum.cit.aet.hephaestus.mentor.composer.ComposerTranscript;
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionClosing;
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionSessions;
import de.tum.cit.aet.hephaestus.mentor.composer.ReviewComposeSandboxKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.host.ConversationTurnContexts;
import de.tum.cit.aet.hephaestus.mentor.conversation.host.ConversationTurnController;
import de.tum.cit.aet.hephaestus.mentor.conversation.host.ConversationTurns;
import de.tum.cit.aet.hephaestus.mentor.conversation.host.TurnContextController;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnContextLoads;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.gateway.CompositionController;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewAnswers;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewAnswersController;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptCaptureFailures;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSandboxController;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSandboxRuns;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxGatewaySessions;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Any process in a sandbox can hold its token (ADR 0079 § Update — a tool may hold the sandbox token), so the gateway,
 * not the loop, refuses every write out of turn. Each call here is what a tool could send with the sandbox's own token,
 * over real HTTP through the gateway connector and its security chain, against the run rows in PostgreSQL. The worker
 * role is off in the test context, so the gateway runs as a small application of its own.
 */
@DisplayName("A sandbox token out of turn Integration")
class SandboxTokenOutOfTurnIntegrationTest extends BaseIntegrationTest {

    private static final AttemptSigningKey KEY = AttemptSigningKey.generate();

    @Autowired
    private AgentSandboxRepository repository;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private AgentRunAuthority authority;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private BucketResolver buckets;

    private final FakeSandboxClaims claims = new FakeSandboxClaims();
    private final HttpClient http = HttpClient.newHttpClient();
    private AgentSandboxes sandboxes;
    private ConfigurableApplicationContext gateway;

    @Autowired
    private ApplicationContext beans;

    private int gatewayPort;
    private long workspace;
    private long otherWorkspace;

    /** The collaborators of the run routes that this harness does not drive; a refused call must touch none. */
    private final ReviewComposeSandboxKind composeKind = mock(ReviewComposeSandboxKind.class);

    private final CompositionSessions compositionSessions = mock(CompositionSessions.class);
    private final CompositionClosing compositionClosing = mock(CompositionClosing.class);
    private final ComposerTranscript composerTranscript = mock(ComposerTranscript.class);
    private final ReviewSandboxRuns reviewRuns = mock(ReviewSandboxRuns.class);
    private final ReviewAnswers reviewAnswers = mock(ReviewAnswers.class);
    private final ResultAdmissionService reviewAdmission = mock(ResultAdmissionService.class);
    private final Object reviewSteps = ReviewStepFixtures.steps();
    private final ConversationTurnContexts turnContexts = mock(ConversationTurnContexts.class);
    private final ConversationTurnCompletion turnCompletion = mock(ConversationTurnCompletion.class);
    private final ConversationTurns turns = mock(ConversationTurns.class);
    private final RunModelUsage usage = mock(RunModelUsage.class);
    private final TurnContextLoads contextLoads = mock(TurnContextLoads.class);

    @BeforeEach
    void startTheGateway() throws Exception {
        workspace = workspaces
                .save(TestEntities.activeWorkspace("out-of-turn-" + UUID.randomUUID()))
                .getId();
        otherWorkspace = workspaces
                .save(TestEntities.activeWorkspace("out-of-turn-" + UUID.randomUUID()))
                .getId();
        sandboxes = new AgentSandboxes(
                repository,
                workspaceLocks,
                runs,
                claims,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(KEY)),
                transactions,
                "http://hephaestus-sandbox-gateway.hephaestus.svc:8081",
                host -> "10.43.0.12",
                new SimpleMeterRegistry());
        var review = new FencedReview(runs);
        var controller = new AgentRunController(
                runs, sandboxes, transactions, List.of(review), mock(SourceCarrierSandboxes.class));
        var application = new SpringApplication(
                GatewayApplication.class,
                Class.forName("de.tum.cit.aet.hephaestus.aimodels.proxy.LlmProxySecurityConfig"),
                Class.forName("de.tum.cit.aet.hephaestus.agentruns.gateway.AgentGatewayErrors"));
        var drain = AgentReviewDrainFixtures.started(beans);
        application.addInitializers(context -> {
            var factory = context.getBeanFactory();
            factory.registerSingleton(
                    "agentNextController",
                    new AgentNextController(
                            sandboxes, List.of(review), drain, AgentNextWaitsFixtures.immediate(beans)));
            factory.registerSingleton("agentRunController", controller);
            factory.registerSingleton(
                    "compositionController",
                    new CompositionController(
                            composeKind, compositionSessions, compositionClosing, composerTranscript));
            factory.registerSingleton(
                    "reviewSandboxController", new ReviewSandboxController(reviewRuns, runs, authority));
            factory.registerSingleton("reviewStepController", ReviewStepFixtures.controller(reviewSteps));
            factory.registerSingleton(
                    "reviewAnswersController",
                    new ReviewAnswersController(
                            reviewAnswers,
                            reviewAdmission,
                            authority,
                            mock(AttemptCaptureFailures.class),
                            mock(AttemptServerErrors.class),
                            mock(ReviewRunKind.class),
                            mock(ReviewAttemptCustody.class),
                            mock(ReviewPermission.class)));
            factory.registerSingleton(
                    "conversationTurnController",
                    new ConversationTurnController(turnContexts, turnCompletion, turns, usage));
            factory.registerSingleton(
                    "turnContextController", new TurnContextController(turnContexts, turns, contextLoads, authority));
            factory.registerSingleton("modelRoute", new ModelRoute());
            factory.registerSingleton("fencedReview", review);
            factory.registerSingleton("sandboxRunArguments", new WebMvcConfigurer() {
                @Override
                public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
                    resolvers.add(new SandboxRunArgumentResolver(runs, authority, Tracer.NOOP));
                }
            });
            factory.registerSingleton("agentSandboxes", sandboxes);
            factory.registerSingleton("attemptCallOwners", SandboxModelProxy.owners(beans));
            factory.registerSingleton("agentRuns", runs);
            factory.registerSingleton("conversationTurnRepository", mock(ConversationTurnRepository.class));
            factory.registerSingleton(
                    "attemptTokenVerifier",
                    new AttemptTokenVerifier(AttemptKeyFixtures.keyring(KEY), new SimpleMeterRegistry()));
            factory.registerSingleton("sandboxGatewaySessions", new SandboxGatewaySessions());
            factory.registerSingleton("proxyAccounting", mock(ProxyAccounting.class));
            // The server's shared buckets, which the gateway's rate limit draws from.
            factory.registerSingleton("bucketResolver", buckets);
            factory.registerSingleton("agentReviewDrain", drain);
            factory.registerSingleton("globalControllerAdvice", new GlobalControllerAdvice());
        });
        gateway = application.run(
                "--server.port=0",
                "--spring.main.banner-mode=off",
                "--spring.mvc.problemdetails.enabled=true",
                // The test profile turns agent jobs off; the gateway belongs to the agent runtime.
                "--" + RuntimeRole.AGENT_ENABLED_PROPERTY + "=true",
                "--hephaestus.sandbox.gateway.port=0");
        gatewayPort = gateway.getBean(SandboxGatewayConnector.class).port();
    }

    @AfterEach
    void stopTheGateway() {
        gateway.close();
    }

    /** A sandbox of a new subject, and its token as its claim carries it. */
    private record Sandbox(AgentSandboxes.LiveSandbox live, String token) {}

    private Sandbox sandbox() {
        return sandbox(workspace, "review:" + UUID.randomUUID());
    }

    private Sandbox sandbox(long workspaceId, String subjectKey) {
        var live = sandboxes.ensure(
                workspaceId, subjectKey, AgentSandboxKind.REVIEW, Instant.now().plus(Duration.ofHours(1)));
        String token = Objects.requireNonNull(claims.created.get(AgentSandboxes.claimName(live.id())))
                .env()
                .get(AgentSandboxes.TOKEN_ENV);
        return new Sandbox(live, Objects.requireNonNull(token));
    }

    /** Queues a run of the sandbox's subject and leases it, as {@code next} does for a kind that the sandbox drives. */
    private AgentRunLease leased(Sandbox sandbox) {
        transactions.executeWithoutResult(status -> runs.enqueue(
                workspace,
                AgentRunKind.REVIEW,
                AgentRunBand.BATCH,
                sandbox.live().subjectKey(),
                null));
        return Objects.requireNonNull(transactions.execute(status ->
                        runs.claimSubject(workspace, sandbox.live().subjectKey(), Set.of(AgentRunKind.REVIEW))))
                .orElseThrow();
    }

    private int call(String method, Sandbox caller, UUID run, int epoch, String route, String body) throws Exception {
        return call(method, caller, run, epoch, route, body, "application/json");
    }

    private int call(String method, Sandbox caller, UUID run, int epoch, String route, String body, String type)
            throws Exception {
        var request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + gatewayPort + "/internal/agent/runs/" + run + "/" + route))
                .header("Authorization", "Bearer " + caller.token())
                .header(SandboxRunArgumentResolver.RUN_HEADER, run.toString())
                .header(SandboxRunArgumentResolver.EPOCH_HEADER, Integer.toString(epoch))
                .header("Content-Type", type)
                .method(method, HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private int model(Sandbox caller, UUID run, int epoch) throws Exception {
        var request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + gatewayPort + "/internal/llm/chat/completions"))
                .header("Authorization", "Bearer " + caller.token())
                .header(SandboxRunArgumentResolver.RUN_HEADER, run.toString())
                .header(SandboxRunArgumentResolver.EPOCH_HEADER, Integer.toString(epoch))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private int renew(Sandbox caller, UUID run, int epoch) throws Exception {
        return call("POST", caller, run, epoch, "lease", "{}");
    }

    private int end(Sandbox caller, UUID run, int epoch, String outcome) throws Exception {
        return call("POST", caller, run, epoch, "end", "{\"outcome\":\"" + outcome + "\"}");
    }

    private AgentRunState state(AgentRunLease lease) {
        return runs.find(new AgentRunRef(lease.runId(), workspace))
                .orElseThrow()
                .getState();
    }

    @Test
    void shouldRefuseEveryWriteWithAStaleEpochAndLeaveTheCurrentClaimAlone() throws Exception {
        var sandbox = sandbox();
        var first = leased(sandbox);
        // The first claim hands the run on, and the next claim of the same sandbox holds it with a later epoch.
        assertThat(end(sandbox, first.runId(), first.epoch(), "handed_on")).isEqualTo(204);
        var current = Objects.requireNonNull(transactions.execute(status ->
                        runs.claimSubject(workspace, sandbox.live().subjectKey(), Set.of(AgentRunKind.REVIEW))))
                .orElseThrow();
        assertThat(current.runId()).isEqualTo(first.runId());

        assertThat(model(sandbox, current.runId(), current.epoch())).isEqualTo(200);
        for (int epoch : new int[] {first.epoch(), current.epoch() + 1}) {
            assertThat(model(sandbox, current.runId(), epoch)).isEqualTo(409);
            assertThat(renew(sandbox, current.runId(), epoch)).isEqualTo(409);
            assertThat(end(sandbox, current.runId(), epoch, "completed")).isEqualTo(409);
            assertThat(end(sandbox, current.runId(), epoch, "handed_on")).isEqualTo(409);
            assertThat(call("GET", sandbox, current.runId(), epoch, "context", ""))
                    .isEqualTo(409);
        }
        assertThat(state(current)).isEqualTo(AgentRunState.LEASED);
        assertThat(renew(sandbox, current.runId(), current.epoch())).isEqualTo(200);
    }

    @Test
    void shouldAnswerARunOfAnotherSubjectAsNoRouteAndLeaveItAlone() throws Exception {
        var tool = sandbox();
        var other = sandbox();
        var lease = leased(other);

        assertThat(renew(tool, lease.runId(), lease.epoch())).isEqualTo(404);
        assertThat(model(tool, lease.runId(), lease.epoch())).isEqualTo(401);
        assertThat(end(tool, lease.runId(), lease.epoch(), "completed")).isEqualTo(404);
        assertThat(end(tool, lease.runId(), lease.epoch(), "unisolated")).isEqualTo(404);
        assertThat(call("GET", tool, lease.runId(), lease.epoch(), "context", ""))
                .isEqualTo(404);

        assertThat(state(lease)).isEqualTo(AgentRunState.LEASED);
        assertThat(sandboxes
                        .authenticate(
                                new AttemptTokenVerifier(AttemptKeyFixtures.keyring(KEY), new SimpleMeterRegistry())
                                        .verifySandbox(other.token()),
                                "127.0.0.1")
                        .sandbox())
                .isPresent();
    }

    private static final UUID STEP = UUID.randomUUID();
    private static final String PRACTICE = "require-a-check";

    /** Every run endpoint of the gateway: the method, the route below the run and its content type. */
    private static final List<String[]> RUN_ROUTES = List.of(
            new String[] {"GET", "context", "application/json"},
            new String[] {"POST", "lease", "application/json"},
            new String[] {"POST", "end", "application/json"},
            new String[] {"POST", "composition/next", "application/json"},
            new String[] {"POST", "composition/tools/read", "application/json"},
            new String[] {"POST", "composition/stop", "application/json"},
            new String[] {"POST", "composition/close", "application/json"},
            new String[] {"GET", "runtime", "application/json"},
            new String[] {"GET", "runtime/workspace", "application/json"},
            new String[] {"POST", "runtime/result", "application/x-tar"},
            new String[] {"POST", "review/calls", "application/json"},
            new String[] {"PUT", "review/calls/" + STEP + "/start", "application/json"},
            new String[] {"PUT", "review/calls/" + STEP, "application/json"},
            new String[] {"PUT", "review/calls/" + STEP + "/log", "application/json"},
            new String[] {"POST", "review/evidence", "application/json"},
            new String[] {"POST", "review/results/check", "application/json"},
            new String[] {"PUT", "review/results/" + PRACTICE, "application/json"},
            new String[] {"POST", "review/end", "application/json"},
            new String[] {"POST", "turn/link-result", "application/json"},
            new String[] {"POST", "turn/link-problem", "application/json"},
            new String[] {"POST", "turn/show-feedback", "application/json"},
            new String[] {"POST", "turn/search", "application/json"},
            new String[] {"POST", "turn/partial", "application/json"},
            new String[] {"POST", "turn/end", "application/json"},
            new String[] {"POST", "turn/sandbox/document", "application/json"},
            new String[] {"POST", "turn/sandbox/load", "application/json"});

    @Test
    void shouldAnswerARunOfAnotherWorkspaceAsNoRouteOnEveryRunEndpointAndWriteNothing() throws Exception {
        var owner = sandbox();
        var lease = leased(owner);
        // A live sandbox of another workspace with the same subject key: only the workspace tells the two apart.
        var intruder = sandbox(otherWorkspace, owner.live().subjectKey());
        // The intruder authenticates: its 404s come from the run's workspace, not from a refused token.
        assertThat(sandboxes
                        .authenticate(
                                new AttemptTokenVerifier(AttemptKeyFixtures.keyring(KEY), new SimpleMeterRegistry())
                                        .verifySandbox(intruder.token()),
                                "127.0.0.1")
                        .sandbox())
                .isPresent();
        var leasedUntil = runs.find(new AgentRunRef(lease.runId(), workspace))
                .orElseThrow()
                .getLeasedUntil();

        for (String[] route : RUN_ROUTES) {
            assertThat(call(route[0], intruder, lease.runId(), lease.epoch(), route[1], body(route), route[2]))
                    .as("%s %s of another workspace's run", route[0], route[1])
                    .isEqualTo(404);
        }

        verifyNoInteractions(
                composeKind,
                compositionSessions,
                compositionClosing,
                composerTranscript,
                reviewRuns,
                reviewSteps,
                reviewAdmission,
                reviewAnswers,
                turnContexts,
                turnCompletion,
                turns,
                usage,
                contextLoads);
        assertThat(state(lease)).isEqualTo(AgentRunState.LEASED);
        assertThat(runs.find(new AgentRunRef(lease.runId(), workspace))
                        .orElseThrow()
                        .getLeasedUntil())
                .isEqualTo(leasedUntil);
        assertThat(renew(owner, lease.runId(), lease.epoch())).isEqualTo(200);
        // The routes exist: the run's own sandbox reaches each of them.
        for (String[] route : RUN_ROUTES) {
            assertThat(call(route[0], owner, lease.runId(), lease.epoch(), route[1], body(route), route[2]))
                    .as("%s %s of the sandbox's own run", route[0], route[1])
                    .isNotEqualTo(404);
        }
    }

    /** A run endpoint that a controller adds joins {@link #RUN_ROUTES}, or this fails. */
    @Test
    void shouldProbeEveryRunEndpointThatAControllerMaps() throws ClassNotFoundException {
        String prefix = "/internal/agent/runs/{runId}/";
        // The scanner's own check has no bean factory, so it leaves out each controller with
        // @ConditionalOnAgentRuntime.
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader reader) {
                return reader.getAnnotationMetadata().isAnnotated(RestController.class.getName());
            }
        };
        Set<String> mapped = new TreeSet<>();
        for (var candidate : scanner.findCandidateComponents("de.tum.cit.aet.hephaestus")) {
            Class<?> controller = Class.forName(Objects.requireNonNull(candidate.getBeanClassName()));
            var root = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String base = root == null || root.path().length == 0 ? "" : root.path()[0];
            for (Method handler : controller.getDeclaredMethods()) {
                var mapping = AnnotatedElementUtils.findMergedAnnotation(handler, RequestMapping.class);
                if (mapping == null) continue;
                String path = base + (mapping.path().length == 0 ? "" : mapping.path()[0]);
                if (!path.startsWith(prefix)) continue;
                for (var method : mapping.method()) mapped.add(method + " " + path.substring(prefix.length()));
            }
        }

        assertThat(RUN_ROUTES.stream()
                        .map(route -> route[0] + " "
                                + route[1].replace("tools/read", "tools/{name}")
                                        .replace(STEP.toString(), "{id}")
                                        .replace(PRACTICE, "{practice}")))
                .containsExactlyInAnyOrderElementsOf(mapped);
    }

    private static String body(String[] route) {
        return route[0].equals("GET") || route[2].equals("application/x-tar") ? "" : "{}";
    }

    @Test
    void shouldRefuseEveryWriteAfterTheRunEndedAndNeverReviveIt() throws Exception {
        var sandbox = sandbox();
        var lease = leased(sandbox);

        assertThat(end(sandbox, lease.runId(), lease.epoch(), "completed")).isEqualTo(204);

        assertThat(renew(sandbox, lease.runId(), lease.epoch())).isEqualTo(409);
        assertThat(model(sandbox, lease.runId(), lease.epoch())).isEqualTo(409);
        assertThat(end(sandbox, lease.runId(), lease.epoch(), "handed_on")).isEqualTo(409);
        assertThat(end(sandbox, lease.runId(), lease.epoch(), "completed")).isEqualTo(409);
        assertThat(call("GET", sandbox, lease.runId(), lease.epoch(), "context", ""))
                .isEqualTo(409);
        assertThat(state(lease)).isEqualTo(AgentRunState.ENDED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "old-image", "0000000000000000000000000000000000000000000000000000000000000000"})
    void shouldRejectAnOldImageBeforeItCanLeaseOrSpendARetry(String engine) throws Exception {
        var sandbox = sandbox();
        var run = Objects.requireNonNull(transactions.execute(status -> runs.enqueue(
                workspace,
                AgentRunKind.REVIEW,
                AgentRunBand.BATCH,
                sandbox.live().subjectKey(),
                null)));
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + gatewayPort + "/internal/agent/next"))
                .header("Authorization", "Bearer " + sandbox.token())
                .POST(HttpRequest.BodyPublishers.noBody());
        if (!engine.isEmpty()) request.header("X-Review-Engine", engine);
        assertThat(http.send(request.build(), HttpResponse.BodyHandlers.discarding())
                        .statusCode())
                .isEqualTo(410);
        var facts = runs.facts(run).orElseThrow();
        assertThat(facts.state()).isEqualTo(AgentRunState.QUEUED);
        assertThat(facts.leaseEpoch()).isZero();
        assertThat(facts.spentAttempts()).isZero();
    }

    @Test
    void shouldRefuseTheTokenOfARevokedSandboxOnEveryRoute() throws Exception {
        var sandbox = sandbox();
        var lease = leased(sandbox);

        assertThat(end(sandbox, lease.runId(), lease.epoch(), "unisolated")).isEqualTo(204);

        assertThat(renew(sandbox, lease.runId(), lease.epoch())).isEqualTo(401);
        assertThat(model(sandbox, lease.runId(), lease.epoch())).isEqualTo(401);
        assertThat(end(sandbox, lease.runId(), lease.epoch(), "completed")).isEqualTo(401);
        var next = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + gatewayPort + "/internal/agent/next"))
                .header("Authorization", "Bearer " + sandbox.token())
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        assertThat(http.send(next, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(401);
        assertThat(state(lease)).isEqualTo(AgentRunState.QUEUED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRefuseAnotherAddressAndTakeBackItsSandbox(boolean modelRoute) throws Exception {
        var sandbox = sandbox();
        var lease = leased(sandbox);
        var token = new AttemptTokenVerifier(AttemptKeyFixtures.keyring(KEY), new SimpleMeterRegistry())
                .verifySandbox(sandbox.token());
        String boundAddress = "10.42.0.7";
        assertThat(sandboxes.authenticate(token, boundAddress).sandbox()).contains(sandbox.live());

        int status = modelRoute
                ? model(sandbox, lease.runId(), lease.epoch())
                : renew(sandbox, lease.runId(), lease.epoch());

        assertThat(status).isEqualTo(401);
        var revoked = repository.findById(sandbox.live().id()).orElseThrow();
        assertThat(revoked.getState()).isEqualTo(AgentSandboxState.DELETING);
        assertThat(revoked.getAddress()).isEqualTo(boundAddress);
        assertThat(sandboxes.authenticate(token, boundAddress).sandbox()).isEmpty();
    }

    /** The server side of a review run as the kinds write it: every end goes through the run's fence. */
    private record FencedReview(AgentRuns runs) implements SandboxRunKind {
        @Override
        public AgentRunKind kind() {
            return AgentRunKind.REVIEW;
        }

        @Override
        public AgentSandboxKind sandbox() {
            return AgentSandboxKind.REVIEW;
        }

        @Override
        public boolean claimed(AgentSandboxes.LiveSandbox sandbox, AgentRunLease lease) {
            return true;
        }

        @Override
        public Optional<ProxyAttempt> attempt(SandboxRun run) {
            return Optional.of(new ProxyAttempt(
                    ProxyAttempt.Caller.REVIEW,
                    run.fence().runId(),
                    run.fence().workspaceId(),
                    run.fence().epoch(),
                    run.fence().runId(),
                    Instant.now().plus(Duration.ofMinutes(10))));
        }

        @Override
        public JsonNode context(SandboxRun run) {
            return JsonNodeFactory.instance.objectNode();
        }

        @Override
        public boolean end(SandboxRun run, Outcome outcome) {
            return switch (outcome) {
                case COMPLETED -> runs.end(run.fence(), AgentRunStopReason.COMPLETED) == AgentRuns.EndOutcome.ENDED;
                case HANDED_ON -> runs.requeue(run.fence(), AgentRuns.Charge.SPEND, Duration.ZERO, null);
            };
        }
    }

    /** The model route as far as authentication decides it: a call that gets here was admitted. */
    @RestController
    static class ModelRoute {
        @PostMapping("/internal/llm/chat/completions")
        String complete() {
            return "routed";
        }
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
    static class GatewayApplication {}
}
