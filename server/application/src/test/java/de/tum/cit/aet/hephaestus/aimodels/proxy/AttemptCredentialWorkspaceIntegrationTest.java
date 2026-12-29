package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentConcurrentWriteAdvice;
import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentGatewayErrorFixtures;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayConnector;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayTestConfiguration;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunArgumentResolver;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallTranscript;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxOwnerFixtures;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.mentor.composer.ComposerConversations;
import de.tum.cit.aet.hephaestus.mentor.composer.ComposerTranscript;
import de.tum.cit.aet.hephaestus.mentor.runtime.Outcome;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.platform.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyViolationException;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyViolations;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewControllerAdvice;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewAnswerGate;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewAnswers;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewAnswersController;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptCaptureFailures;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewEnd;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxGatewaySessions;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.ReviewAnswerFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The results routes and the model route take their workspace from the caller's sandbox credential. Real HTTP reaches
 * the gateway and the controllers with the database tenancy check enabled. Each write leaves another workspace's review
 * and a composition of another workspace's matching subject as they were.
 */
class AttemptCredentialWorkspaceIntegrationTest extends AbstractResultAdmissionIntegrationTest {

    private static final AttemptSigningKey KEY = AttemptSigningKey.generate();
    private static final LlmApiProtocol COMPLETIONS = LlmApiProtocol.OPENAI_COMPLETIONS;
    private static final SourceKind SOURCE = new SourceKind("scm.pull-request.core");
    private static final String CAPTURED = "a".repeat(64);

    /** Every table that a results route or a composer's model call reads or writes, by its workspace. */
    private static final List<String> TOUCHED = List.of(
            "review",
            "review_practice",
            "review_item",
            "review_job",
            "review_step",
            "review_composition_basis",
            "result",
            "agent_run",
            "composer_transcript_part");

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ReviewPracticeRepository pinnedPractices;

    @Autowired
    private ComposerTranscript transcript;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private EntityManager entities;

    @MockitoSpyBean
    private AttemptCopyReceipts reviewCopies;

    private final AttemptTokenIssuer issuer = new AttemptTokenIssuer(AttemptKeyFixtures.keyring(KEY));
    private final HttpClient http = HttpClient.newHttpClient();
    /** The model provider behind the proxy; the proxy's own routing and ledger have their own tests. */
    private final LlmProxyService provider = mock(LlmProxyService.class);

    private AgentSandboxes sandboxes;
    private ConfigurableApplicationContext gateway;
    private int port;

    /** A running review attempt and the credential its sandbox holds. */
    private record Attempt(ReviewAdmissionData.Pending pending, UUID runId, int epoch, String token) {
        long workspaceId() {
            return pending.review().getWorkspaceId();
        }
    }

    @BeforeEach
    void startTheGateway() {
        sandboxes = SandboxOwnerFixtures.owner(beans, issuer, runs);
        var controller = new LlmProxyController(provider, transcript, mock(ProxyAccounting.class), json);
        var authority = mock(AgentRunAuthority.class);
        var reviewPermission = mock(ReviewPermission.class);
        when(reviewPermission.askHeld(any())).thenReturn(new ReviewPermission.May(Set.of()));
        doNothing().when(reviewCopies).ensureAttemptFolder(any());
        doReturn(true).when(reviewCopies).vouchesForLiveAttempt(any(ResultAdmissionService.AdmissionIdentity.class));
        doReturn(Optional.of(UUID.randomUUID())).when(reviewCopies).completeReceipt(any());
        doReturn(true).when(reviewCopies).holdVouchingReceipt(any(), any());
        doAnswer(call -> call.<Supplier<?>>getArgument(1).get())
                .when(reviewCopies)
                .readLiveCopy(any(), any());
        var results = new ReviewAnswersController(
                new ReviewAnswerGate(
                        beans.getBean(ResultAdmissionService.class),
                        authority,
                        mock(AttemptCaptureFailures.class),
                        mock(AttemptServerErrors.class),
                        reviewPermission),
                beans.getBean(ReviewAnswers.class),
                beans.getBean(ReviewEnd.class),
                new ReviewAttemptCustody(runs));
        var application = new SpringApplication(GatewayApplication.class, LlmProxySecurityConfig.class);
        application.addInitializers(context -> {
            var factory = context.getBeanFactory();
            factory.registerSingleton("llmProxyController", controller);
            factory.registerSingleton("reviewAnswersController", results);
            factory.registerSingleton("agentRunAuthority", authority);
            factory.registerSingleton("composeRuns", new ComposeRuns());
            factory.registerSingleton("sandboxGatewaySessions", new SandboxGatewaySessions());
            factory.registerSingleton("agentSandboxes", sandboxes);
            factory.registerSingleton("agentRuns", runs);
            factory.registerSingleton("attemptCallOwners", CallOwnerFixtures.owners(beans));
            factory.registerSingleton("tracer", beans.getBean(Tracer.class));
            factory.registerSingleton(
                    "attemptTokenVerifier",
                    new AttemptTokenVerifier(AttemptKeyFixtures.keyring(KEY), new SimpleMeterRegistry()));
            factory.registerSingleton("proxyAccounting", mock(ProxyAccounting.class));
            factory.registerSingleton("bucketResolver", beans.getBean(BucketResolver.class));
            factory.registerSingleton("agentGatewayErrors", AgentGatewayErrorFixtures.errors());
            factory.registerSingleton("agentConcurrentWriteAdvice", new AgentConcurrentWriteAdvice());
            factory.registerSingleton("reviewControllerAdvice", new ReviewControllerAdvice());
            factory.registerSingleton("globalControllerAdvice", new GlobalControllerAdvice());
        });
        gateway = application.run(
                "--server.port=0",
                "--server.shutdown=immediate",
                "--spring.main.banner-mode=off",
                "--spring.mvc.problemdetails.enabled=true",
                "--" + RuntimeRole.AGENT_ENABLED_PROPERTY + "=true",
                "--hephaestus.sandbox.gateway.port=0");
        port = gateway.getBean(SandboxGatewayConnector.class).port();
    }

    @AfterEach
    void stopTheGateway() {
        gateway.close();
    }

    @Test
    void shouldEndOnlyThePracticeOfTheCredentialsWorkspace() throws Exception {
        var scenario = data.scenario();
        var attempt = attempt(scenario);
        long other = attempt(data.inAnotherWorkspace(scenario)).workspaceId();
        var before = rows(other);
        double refused = TenancyViolations.count(meters);

        var saved = save(attempt, scenario);

        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(204);
        assertThat(practiceReason(attempt)).isEqualTo("WORKFLOW_FAILED");
        assertThat(rows(other)).isEqualTo(before);
        assertThat(TenancyViolations.count(meters)).isEqualTo(refused);
    }

    @Test
    void shouldRefuseToSaveWhenTheCopyIsGoneAfterTheFirstCheck() throws Exception {
        var scenario = data.scenario();
        var attempt = attempt(scenario);
        // Only the first check sees the copy. Reading and rechecking use the actual empty receipt store.
        doReturn(true)
                .doCallRealMethod()
                .when(reviewCopies)
                .vouchesForLiveAttempt(any(ResultAdmissionService.AdmissionIdentity.class));
        doCallRealMethod().when(reviewCopies).readLiveCopy(any(), any());

        var saved = save(attempt, scenario);

        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(409);
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM review_item WHERE workspace_id = ? AND review_id = ? AND practice_id = ?",
                        String.class,
                        attempt.workspaceId(),
                        attempt.pending().review().getId(),
                        scenario.practice().getId()))
                .isEqualTo("LISTED");
    }

    /** A capture read that catches a refused statement still leaves a count before the gateway saves. */
    @Test
    void shouldCountARefusedStatementWhileTheSaveKeepsItsOwnWorkspace() throws Exception {
        var scenario = data.scenario();
        var attempt = attempt(scenario);
        long other = attempt(data.inAnotherWorkspace(scenario)).workspaceId();
        doAnswer(call -> {
                    assertThatThrownBy(() -> entities.createNativeQuery("SELECT count(*) FROM review_practice")
                                    .getSingleResult())
                            .isInstanceOfAny(TenancyViolationException.class, PersistenceException.class);
                    return null;
                })
                .when(reviewCopies)
                .ensureAttemptFolder(any());
        var before = rows(other);
        double refused = TenancyViolations.count(meters, "review_practice");

        var saved = save(attempt, scenario);

        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(204);
        assertThat(practiceReason(attempt)).isEqualTo("WORKFLOW_FAILED");
        assertThat(rows(other)).isEqualTo(before);
        assertThat(TenancyViolations.count(meters, "review_practice")).isGreaterThan(refused);
    }

    @Test
    void shouldSealTheAttemptOfTheCredentialsWorkspaceAndLeaveTheOtherWorkspaceAlone() throws Exception {
        var scenario = data.scenario();
        var attempt = attempt(scenario);
        long other = attempt(data.inAnotherWorkspace(scenario)).workspaceId();
        var before = rows(other);
        double refused = TenancyViolations.count(meters);

        var saved = save(attempt, scenario);
        var sealed = review(attempt, "POST", "end", json.createObjectNode());
        var late = save(attempt, scenario);

        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(204);
        assertThat(sealed.statusCode()).as(sealed.body()).isEqualTo(204);
        assertThat(jdbc.queryForObject(
                        "SELECT admission_digest FROM review_job WHERE workspace_id = ? AND id = ?",
                        String.class,
                        attempt.workspaceId(),
                        attempt.pending().jobId()))
                .isNotNull();
        assertThat(late.statusCode()).as(late.body()).isEqualTo(409);
        assertThat(rows(other)).isEqualTo(before);
        assertThat(TenancyViolations.count(meters)).isEqualTo(refused);
    }

    @Test
    void shouldServeAndReplayTheComposersAnswerOfTheSandboxsWorkspaceAndLeaveTheOtherWorkspaceAlone() throws Exception {
        long workspace = data.scenario().workspace().getId();
        long other = data.scenario().workspace().getId();
        String subject = "review:" + UUID.randomUUID();
        var own = composing(workspace, subject);
        var foreign = composing(other, subject);
        JsonNode first = ComposerConversations.conversation(COMPLETIONS).getFirst();
        byte[] request = bytes(first.get("request"));
        byte[] answer = bytes(first.get("answer"));
        ObjectNode foreignAnswer = (ObjectNode) first.get("answer").deepCopy();
        foreignAnswer.put("system_fingerprint", "another-workspace");
        var session = ComposerConversations.session(COMPLETIONS, "Compose the review.");
        // The same conversation of the same subject in another workspace, already served there with its own answer.
        transactions.executeWithoutResult(status -> {
            transcript.issued(own.fence(), session);
            transcript.issued(foreign.fence(), session);
        });
        var forward = (CallTranscript.Forward)
                transcript.check(other, foreign.runId(), foreign.epoch(), COMPLETIONS, request);
        transactions.executeWithoutResult(status ->
                transcript.served(other, foreign.runId(), foreign.epoch(), COMPLETIONS, forward, bytes(foreignAnswer)));
        var live = sandboxes.ensure(workspace, subject, AgentSandboxKind.REVIEW);
        String token = issuer.issueForSandbox(
                live.id(), workspace, subject, Instant.now().plusSeconds(600));
        doReturn(ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(answer))
                .when(provider)
                .proxy(any(), any(), any(), any(), any());
        var before = rows(other);
        double refused = TenancyViolations.count(meters);

        var served = model(token, own, request);
        // The composer lost the answer and sends the conversation again: it gets the answer this claim was served.
        var replayed = model(token, own, request);

        assertThat(served.statusCode()).isEqualTo(200);
        assertThat(served.body()).isEqualTo(answer);
        assertThat(replayed.statusCode()).isEqualTo(200);
        assertThat(replayed.body()).isEqualTo(answer);
        verify(provider, times(1)).proxy(any(), any(), any(), any(), any());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM composer_transcript_part"
                                + " WHERE workspace_id = ? AND run_id = ? AND kind = 'SERVED'",
                        Long.class,
                        workspace,
                        own.runId()))
                .isOne();
        assertThat(rows(other)).isEqualTo(before);
        assertThat(TenancyViolations.count(meters)).isEqualTo(refused);
    }

    /** The scenario's pending review with its job running at attempt 0, as the runtime reports it. */
    private Attempt attempt(ReviewIntegrationData.Scenario scenario) {
        var pending = admissions.pending(
                scenario,
                Instant.now(),
                Objects.requireNonNull(scenario.account().getId()));
        admissions.running(pending, 0);
        // Each step rechecks the review, and the recheck reads the model that the job froze.
        var model = new FrozenModel(
                LlmApiProtocol.OPENAI_COMPLETIONS,
                "https://model.invalid/v1",
                "model",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false);
        jdbc.update(
                "UPDATE review_job SET config_snapshot=CAST(? AS jsonb) WHERE id=?",
                json.writeValueAsString(
                        new ConfigSnapshot(ConfigSnapshot.SCHEMA_VERSION, model, null, null, 600).toJson(json)),
                pending.jobId());
        long workspaceId = pending.review().getWorkspaceId();
        UUID reviewId = pending.review().getId();
        // The attempt's copies of person data are complete and vouch for it, so admission keeps their authority.
        when(custody.find(eq(workspaceId), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)));
        when(runtime.activeJobIds(workspaceId, reviewId)).thenReturn(Set.of(pending.jobId()));
        when(runtime.unsettledJobIds(workspaceId, reviewId)).thenReturn(Set.of());
        when(runtime.runtime(workspaceId, reviewId))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        pending.jobId(),
                        ReviewJobStatus.RUNNING,
                        0,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        "test-trace")))));
        var capture = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        workspaceId, reviewId, scenario.practice().getId())
                .orElseThrow();
        var facts = json.createObjectNode();
        facts.putObject("sourceFingerprints").put(SOURCE.value(), CAPTURED);
        capture.setCaptureDecision(facts);
        pinnedPractices.saveAndFlush(capture);
        UUID runId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT run_id FROM review_job WHERE id = ?", UUID.class, pending.jobId()));
        int epoch = Objects.requireNonNull(
                jdbc.queryForObject("SELECT lease_epoch FROM agent_run WHERE id = ?", Integer.class, runId));
        String subject = Objects.requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id = ?", String.class, runId));
        jdbc.update(
                "UPDATE review_job SET capture='{}'::jsonb WHERE workspace_id=? AND id=?",
                workspaceId,
                pending.jobId());
        UUID copy = UUID.randomUUID();
        jdbc.update(
                "UPDATE review_job SET evidence_copy_id=? WHERE workspace_id=? AND id=?",
                copy,
                workspaceId,
                pending.jobId());
        jdbc.update(
                "UPDATE review_item SET evidence_copy_id=? WHERE workspace_id=? AND job_id=?",
                copy,
                workspaceId,
                pending.jobId());
        var sandbox = sandboxes.ensure(workspaceId, subject, AgentSandboxKind.REVIEW);
        Instant work = Instant.now().plus(Duration.ofMinutes(10));
        return new Attempt(pending, runId, epoch, issuer.issueForSandbox(sandbox.id(), workspaceId, subject, work));
    }

    /** A leased {@code review_compose} run of the subject in the workspace. */
    private AgentRunLease composing(long workspaceId, String subject) {
        transactions.executeWithoutResult(
                status -> runs.enqueue(workspaceId, AgentRunKind.REVIEW_COMPOSE, AgentRunBand.BATCH, subject, null));
        return Objects.requireNonNull(transactions.execute(
                        status -> runs.claimSubject(workspaceId, subject, Set.of(AgentRunKind.REVIEW_COMPOSE))))
                .orElseThrow();
    }

    private String practiceReason(Attempt attempt) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT reason FROM review_item WHERE workspace_id = ? AND review_id = ? AND practice_id = ?",
                String.class,
                attempt.workspaceId(),
                attempt.pending().review().getId(),
                attempt.pending().scenario().practice().getId()));
    }

    /** Every row of the workspace in the tables these routes touch, as text. */
    private List<String> rows(long workspaceId) {
        var rows = new ArrayList<String>();
        for (String table : TOUCHED)
            rows.addAll(jdbc.queryForList(
                    "SELECT '" + table + " ' || to_jsonb(t)::text FROM " + table
                            + " t WHERE workspace_id = ? ORDER BY 1",
                    String.class,
                    workspaceId));
        return rows;
    }

    private HttpResponse<String> save(Attempt attempt, ReviewIntegrationData.Scenario scenario) throws Exception {
        var identity = new ResultAdmissionService.AdmissionIdentity(
                attempt.pending().jobId(), attempt.workspaceId(), 0, attempt.runId());
        var failure = json.valueToTree(
                ReviewAnswerFixtures.failure(identity, scenario.practice().getSlug(), ReviewStopReason.WORKFLOW_FAILED)
                        .end());
        return review(attempt, "PUT", "results/" + scenario.practice().getSlug(), failure);
    }

    private HttpResponse<String> review(Attempt attempt, String method, String route, JsonNode body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + port + "/internal/agent/runs/" + attempt.runId() + "/review/" + route))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + attempt.token())
                .header(SandboxRunArgumentResolver.RUN_HEADER, attempt.runId().toString())
                .header(SandboxRunArgumentResolver.EPOCH_HEADER, Integer.toString(attempt.epoch()))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<byte[]> model(String token, AgentRunLease run, byte[] body) throws Exception {
        var request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/internal/llm" + COMPLETIONS.upstreamPath()))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token)
                .header(SandboxRunArgumentResolver.RUN_HEADER, run.runId().toString())
                .header(SandboxRunArgumentResolver.EPOCH_HEADER, Integer.toString(run.epoch()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private static byte[] bytes(JsonNode node) {
        return node.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * The composer's run as the gateway resolves it: the sandbox token names the workspace and subject, and the run in
     * the headers resolves only within them. The attempt is the run's own claim.
     */
    private static final class ComposeRuns implements SandboxRunKind {
        @Override
        public AgentRunKind kind() {
            return AgentRunKind.REVIEW_COMPOSE;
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
            return false;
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
