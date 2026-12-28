package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure.CAPACITY_LEASE_ENDED;
import static de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure.GATEWAY_ERROR;
import static de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure.UPSTREAM_PAUSED;
import static de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure.UPSTREAM_STALLED;
import static de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure.UPSTREAM_STATUS;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.config.ModelAssignmentLimits;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.PracticeSession;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.StepRefused;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionHealth;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.proxy.ProxyRequestBody.PreparedBody;
import de.tum.cit.aet.hephaestus.aimodels.proxy.ProxyStreamingUtils.StreamOutcome;
import de.tum.cit.aet.hephaestus.aimodels.proxy.ProxyStreamingUtils.UpstreamResult;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.Serial;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.netty.Connection;
import reactor.netty.http.client.HttpClientRequest;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

// The authenticated token chooses the model and upstream; callers cannot supply hosts, paths, or credentials.
@Service
@ConditionalOnAgentRuntime
class LlmProxyService {

    private static final Logger log = LoggerFactory.getLogger(LlmProxyService.class);
    /** Past the idle bound on a response, so that the idle bound answers and this one only stops a stuck call. */
    private static final Duration BLOCK_TIMEOUT = LlmProxyWebClientConfig.IDLE.plusSeconds(10);

    private static final String PROXY_PATH_PREFIX = "/internal/llm";

    /** The refusal of a model call after its review attempt's work deadline. */
    static final String WORK_TIME_OVER = "This review's work time has ended; it makes no more model calls.";

    static final String NOT_STREAMED_MESSAGE =
            "The model proxy serves only streamed chat calls: set \"stream\": true on the request.";

    static final String READ_STALLED = "the model provider sent nothing within the proxy's read timeout";

    /** How long a conversation call can wait out a provider's refusal, as its person is watching. */
    static final Duration TURN_ABSORB_WINDOW = Duration.ofSeconds(30);

    /** Time for other calls. The caller needs time for retries and must end a failed attempt on time. */
    static final Duration REVIEW_ABSORB_WINDOW = Duration.ofMinutes(2);

    /** Names the rule that refused the call so an in-process caller can ignore the response text. */
    static final String REFUSAL_HEADER = "Hephaestus-Proxy-Refusal";

    /**
     * Marks the failure of a call that left for the provider and got no answer: the provider may bill it, and its row
     * keeps its cost bound. A failure without the mark cost nothing.
     */
    static final String UNANSWERED_HEADER = "Hephaestus-Proxy-Unanswered";

    /**
     * The words of a stall. They say "timed out", which the review runner's model client retries
     * ({@code pi-provider-usage.spec.ts} pins it); a conversation host stops the turn on the code instead.
     */
    static final String FIRST_BYTE_STALLED = "the model provider timed out: it sent no first byte within %d seconds";

    private static final String CAPACITY_LEASE_ENDED_MESSAGE = "The model capacity lease ended.";

    static final String STREAM_STALLED = "the model provider's stream timed out: it sent nothing for %d seconds";

    private @Nullable EvaluationObservations evaluation;

    @Autowired(required = false)
    void setEvaluationObservations(EvaluationObservations observer) {
        evaluation = observer;
    }

    private final WebClient webClient;
    private final LlmModelResolver resolver;
    private final ObjectMapper objectMapper;
    private final ProxyStallErrors errors;
    private final ProxyAccounting accounting;
    private final AttemptCallGuard attemptCalls;
    private final ProxyRequestPolicy requestPolicy;
    private final Tracer tracer;
    private final ProxyRoutingService routingService;
    private final ProxyRefusals refusals;
    private final ProxyCallsInFlight callsInFlight;
    private final LlmConnectionHealth health;
    private final Bounds silenceBounds;
    private final LlmCallPermits callPermits;

    LlmProxyService(
            Tracer tracer,
            WebClient llmProxyWebClient,
            LlmModelResolver llmModelResolver,
            ObjectMapper objectMapper,
            ProxyAccounting accounting,
            ProxyRequestPolicy requestPolicy,
            AttemptCallGuard attemptCalls,
            ProxyRoutingService routingService,
            ProxyCallsInFlight callsInFlight,
            LlmConnectionHealth health,
            LlmCallPermits callPermits,
            ConversationCallProperties conversationProperties) {
        this.tracer = tracer;
        this.webClient = llmProxyWebClient;
        this.resolver = llmModelResolver;
        this.objectMapper = objectMapper;
        this.errors = new ProxyStallErrors(objectMapper);
        this.accounting = accounting;
        this.requestPolicy = requestPolicy;
        this.attemptCalls = attemptCalls;
        this.routingService = routingService;
        this.refusals = new ProxyRefusals(accounting, requestPolicy, routingService);
        this.callsInFlight = callsInFlight;
        this.health = health;
        this.silenceBounds =
                new Bounds(conversationProperties.modelFirstByteTimeout(), conversationProperties.modelIdleTimeout());
        this.callPermits = callPermits;
    }

    public @Nullable ResponseEntity<?> proxy(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpHeaders incomingHeaders,
            byte @Nullable [] body) {
        return proxy(request, response, incomingHeaders, body, null);
    }

    /**
     * Serves a sandbox's streamed model call. A call without streaming stays silent until the whole answer is ready.
     * The silence limit could cut off a long generation. The capability probe runs within that limit and calls
     * {@link #serve} directly.
     *
     * @param capture receives a copy of each chunk of a streamed answer, before the client does
     */
    public @Nullable ResponseEntity<?> proxy(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpHeaders incomingHeaders,
            byte @Nullable [] body,
            @Nullable Consumer<byte[]> capture) {
        ProxyRouting routing = authenticatedRouting();
        ResponseEntity<String> rejected = validateSafeSurface(request);
        if (rejected != null) return rejected;
        LlmApiProtocol protocol = LlmApiProtocol.parse(routing.apiProtocol())
                .filter(parsed -> parsed.serves(ModelKind.CHAT))
                .orElse(null);
        if (protocol == null || !(PROXY_PATH_PREFIX + protocol.upstreamPath()).equals(request.getRequestURI())) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ProblemDetail.forStatus(HttpStatus.NOT_FOUND));
        }
        if (body == null || body.length == 0) return ResponseEntity.badRequest().body("Request body is required");
        rejected = validateJsonObject(body);
        if (rejected != null) return rejected;
        if (routing.attempt().sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT
                && !Objects.toString(routing.modelId(), "")
                        .equals(incomingHeaders.getFirst(ProxyRouting.DRAFT_MODEL_HEADER)))
            return refusals.of(HttpStatus.FORBIDDEN, ProxyRefusal.AI_CHOICE, ProxyRefusals.AI_CHOICE_REFUSED);
        if (!requestsStream(body))
            return refusals.of(HttpStatus.BAD_REQUEST, ProxyRefusal.NOT_STREAMED, NOT_STREAMED_MESSAGE);
        return serve(routing, protocol, response, incomingHeaders, body, capture);
    }

    /**
     * Serves one call on a routing: the AI-choice, budget, connection, deadline and usage rules.
     * A null response serves a server step in-process: the call must not stream, and a
     * provider that answers with a stream anyway is refused.
     *
     * @param capture receives a copy of each chunk of a streamed answer, before the client does
     */
    @SuppressWarnings("try") // The scope installs the current span and restores it on close.
    @Nullable
    ResponseEntity<?> serve(
            ProxyRouting routing,
            LlmApiProtocol protocol,
            @Nullable HttpServletResponse response,
            HttpHeaders incomingHeaders,
            byte[] body,
            @Nullable Consumer<byte[]> capture) {
        accounting.recordGatewayRequest(body.length);
        // Begun first and closed last, so that nothing before the provider call can leave it open for the turn's end.
        try (var evaluationCall = evaluation == null
                        ? null
                        : evaluation.beginCall(
                                EvaluationObservations.CallKind.MODEL,
                                routing.sourceId().toString());
                ProxyCallsInFlight.Call inFlight = callsInFlight.begin(routing.attempt())) {
            String requestSha256 = ProvenanceDigest.sha256Hex(body);
            if (evaluation != null)
                evaluation.record(new EvaluationObservations.ModelCall(
                        routing.workspaceId(),
                        routing.attempt().runId(),
                        routing.sourceId(),
                        routing.modelId(),
                        requestSha256));
            MDC.put(StructuredLogKeys.PROXY_PRINCIPAL, routing.principalDescription());
            MDC.put(StructuredLogKeys.PROXY_API_PROTOCOL, routing.apiProtocol());
            String operation = "chat";
            Span span = tracer.spanBuilder()
                    .name("gen_ai." + operation)
                    .kind(Span.Kind.CLIENT)
                    .tag("gen_ai.operation.name", operation)
                    .tag("hephaestus.pi_request.sha256", requestSha256)
                    .start();
            if (routing.attempt().sourceType() != UsageSourceType.PRODUCT_FEEDBACK_DRAFT
                    && routing.attempt().sourceType() != UsageSourceType.PROBE
                    && routing.sourceId() != null)
                span.tag("hephaestus.job.id", routing.sourceId().toString());
            if (routing.workspaceId() != null) span.tag("hephaestus.workspace.id", routing.workspaceId());
            long started = System.nanoTime();
            String ended = "error";
            try (var ignored = tracer.withSpan(span)) {
                var result = forward(routing, protocol, response, incomingHeaders, body, capture, span, inFlight);
                int status = classifyFailure(result, response, inFlight);
                ended = Integer.toString(status);
                span.tag("http.response.status_code", status);
                if (status >= 400) recordSpanError(span, Integer.toString(status));
                return routing.attempt().sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT && result != null
                        ? errors.draftResponse(result, inFlight.failure())
                        : result;
            } catch (RuntimeException e) {
                ended = e.getClass().getSimpleName();
                recordSpanError(span, e.getClass().getSimpleName());
                throw e;
            } finally {
                // One line per model call of a conversation turn, as for its tool calls (ConversationToolCalls): a turn
                // that
                // keeps
                // calling shows as a run of them. A retry of a failed call is its own line, and a failed call a
                // warning.
                if (routing.attempt().sourceType() == UsageSourceType.CONVERSATION_TURN) {
                    ModelCallFailure failure = inFlight.failure();
                    LoggingEventBuilder line = log.atLevel(failure == null ? Level.INFO : Level.WARN)
                            .addKeyValue("event.name", "conversation.turn.model_call")
                            .addKeyValue("turn.id", routing.attempt().sourceId())
                            .addKeyValue("turn.attempt", routing.attempt().number())
                            .addKeyValue("outcome", ended)
                            .addKeyValue(
                                    "duration.ms",
                                    Duration.ofNanos(System.nanoTime() - started)
                                            .toMillis());
                    if (failure != null) {
                        line = line.addKeyValue("failure", failure.kind());
                        if (failure.status() != null) line = line.addKeyValue("failure.status", failure.status());
                    }
                    line.log(failure == null ? "conversation model call" : "conversation model call failed");
                }
                span.end();
                MDC.remove(StructuredLogKeys.PROXY_PRINCIPAL);
                MDC.remove(StructuredLogKeys.PROXY_API_PROTOCOL);
            }
        }
    }

    /** Classifies proxy refusals before the call's row ends, so another replica can read the failure at turn end. */
    private static int classifyFailure(
            @Nullable ResponseEntity<?> result, @Nullable HttpServletResponse response, ProxyCallsInFlight.Call call) {
        int status = result == null
                ? Objects.requireNonNull(response).getStatus()
                : result.getStatusCode().value();
        if (status >= 400 && call.failure() == null) {
            String refused = result == null ? null : result.getHeaders().getFirst(REFUSAL_HEADER);
            call.failed(
                    refused == null
                            ? new ModelCallFailure(GATEWAY_ERROR, status)
                            : ProxyRefusal.failure(refused, status));
        }
        return status;
    }

    /**
     * The ledger row of one proxied call ({@link ProxyCallLedger}). It opens before the call's first upstream request
     * and ends once: with the usage of a served answer, with nothing for a provider's error answer, which the provider
     * does not bill, and unverifiable on every other way out, as a call whose provider may have billed it.
     */
    private final class CallRow {
        private final ProxyRouting routing;
        private final ProxyCallLedger.Bound bound;
        private final ProxyCallsInFlight.Call inFlight;
        private final @Nullable PracticeSession session;
        private @Nullable UUID id;
        private LlmUsageRecorder.@Nullable CallUsage unmeasured;
        private boolean ended;

        /**
         * @param inputBytes the bytes of the call's request, which bound its input tokens
         * @param outputTokens the output tokens that bound the call; {@code null} when nothing bounds them
         */
        CallRow(
                ProxyRouting routing,
                long inputBytes,
                @Nullable Long outputTokens,
                ProxyCallsInFlight.Call inFlight,
                @Nullable PracticeSession session) {
            this.routing = routing;
            this.session = session;
            this.bound = new ProxyCallLedger.Bound(inputBytes, outputTokens);
            this.inFlight = inFlight;
        }

        /** Where the call's practice session stands in its job's start order; read only once the call may run. */
        @Nullable
        Integer sessionRank() {
            return accounting.calls().sessionRank(routing, session == null ? null : session.practiceId());
        }

        /** An upstream request leaves now; the first one opens the row. */
        void sending(String upstreamModel) {
            if (id == null) id = accounting.calls().open(routing, bound, upstreamModel, session);
            unmeasured = null;
        }

        /**
         * The connection's breaker refused the call. When an earlier try of a busy call opened the row already, the row
         * ends with the pause as its failure.
         */
        void paused(String upstreamModel) {
            if (id == null) accounting.calls().recordPaused(routing, upstreamModel, session);
        }

        /** The provider answered the last request with an error status. */
        void answeredWithError() {
            unmeasured = LlmUsageRecorder.CallUsage.NONE;
        }

        /**
         * The send was refused, or no connection was made, before any byte of the last request left, so its provider
         * billed nothing. A caller asks again, and each such try must not keep a cost bound against the workspace's
         * spend.
         */
        void notSent() {
            unmeasured = LlmUsageRecorder.CallUsage.NONE;
        }

        /** A served answer, with the usage it reported or {@code null} when it reported none. */
        void measured(@Nullable ProxyTokenUsage usage) {
            unmeasured = usage == null ? null : ProxyCallLedger.usage(usage);
        }

        void end() {
            finish(unmeasured);
        }

        private void finish(LlmUsageRecorder.@Nullable CallUsage usage) {
            UUID call = id;
            if (call == null || ended) return;
            ended = true;
            accounting.calls().complete(routing, call, usage, inFlight.failure());
        }
    }

    /** The fence of a call failed before the request left. */
    private static final class FenceFailed extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final RuntimeException failure;

        FenceFailed(RuntimeException failure) {
            super(failure);
            this.failure = failure;
        }
    }

    /** Sent by {@link #forwardWithinScanBudget} when the call must wait in line again. */
    private static final class AskAgain extends ResponseEntity<Void> {
        AskAgain() {
            super(HttpStatus.TOO_MANY_REQUESTS);
        }
    }

    /**
     * A refusal can wait if the caller received nothing and the provider's pause ends in time.
     * A 503 without {@code Retry-After} can indicate an outage. Tell the caller and the connection's breaker at once.
     */
    private static boolean absorbs(UpstreamResult upstream, Duration asked, Instant absorbUntil) {
        byte[] body = upstream.body();
        if (upstream.streamOutcome() != null || body == null) return false;
        Instant now = now();
        if (upstream.status() == 503 && RetryAfter.parse(upstream.headers(), now) == null) return false;
        return !now.plus(asked).isAfter(absorbUntil);
    }

    private @Nullable ResponseEntity<?> forward(
            ProxyRouting routing,
            LlmApiProtocol protocol,
            @Nullable HttpServletResponse response,
            HttpHeaders incomingHeaders,
            byte[] body,
            @Nullable Consumer<byte[]> capture,
            Span span,
            ProxyCallsInFlight.Call call) {
        if (workTimeOver(routing)) return refusals.of(HttpStatus.FORBIDDEN, ProxyRefusal.WORK_TIME, WORK_TIME_OVER);
        // Before the scan lock, so a call past the cap holds no thread while the attempt's previous call runs.
        if (call.isOverCap()) {
            // A refused client asks again each second, so the counter carries the signal, not this line.
            log.debug(
                    "Model call refused, its attempt has its most calls in flight: principal={}",
                    routing.principalDescription());
            accounting.refused(ProxyRefusal.CALLS_IN_FLIGHT);
            // 429, so a model client asks again once one of the attempt's calls has ended.
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, "1")
                    .header(REFUSAL_HEADER, ProxyRefusal.CALLS_IN_FLIGHT.name())
                    .body("This attempt already has its most model calls in flight.");
        }
        // A scan call may wait for its attempt's previous call, at most until the work deadline.
        var session = routing.attempt().sourceType() == UsageSourceType.REVIEW_JOB
                ? ProxyCallLedger.namedSession(incomingHeaders)
                : null;
        Long practiceId = session == null ? null : session.practiceId();
        var lease = attemptCalls.acquire(routing, body, practiceId);
        CallRow row = null;
        try {
            Long outputBound;
            try {
                outputBound = OutputLimit.bound(protocol, routing.outputLimit(), objectMapper.readTree(body));
            } catch (OutputLimit.Refused unbounded) {
                if (routing.outputLimit() == null)
                    log.warn(
                            "Model call refused: the model has no output limit, scope={}, modelId={}",
                            routing.connectionScope(),
                            routing.modelId());
                return ResponseEntity.badRequest().body(unbounded.getMessage());
            } catch (JacksonException unreadable) {
                return ResponseEntity.badRequest().body("Request body must be valid JSON");
            }
            row = new CallRow(routing, body.length, outputBound, call, session);
            if (workTimeOver(routing)) return refusals.of(HttpStatus.FORBIDDEN, ProxyRefusal.WORK_TIME, WORK_TIME_OVER);
            // A provider's limit should slow a call, not fail it. It must still be heard: past this, or when the
            // provider
            // asks for longer, its answer reaches the caller as the failure it is.
            Instant absorbUntil = now().plus(routing.conversationTurn() ? TURN_ABSORB_WINDOW : REVIEW_ABSORB_WINDOW);
            ResponseEntity<?> answer;
            do {
                answer = forwardWithinScanBudget(
                        routing, protocol, response, incomingHeaders, body, capture, span, call, row, absorbUntil);
            } while (answer instanceof AskAgain);
            classifyFailure(answer, response, call);
            return answer;
        } catch (RuntimeException failure) {
            call.failed(new ModelCallFailure(GATEWAY_ERROR, null));
            throw failure;
        } finally {
            // Before the scan lease: the attempt's next scan call reads this call's spend.
            if (row != null) row.end();
            lease.ifPresent(AttemptCallLimits.Hold::close);
        }
    }

    private @Nullable ResponseEntity<?> forwardWithinScanBudget(
            ProxyRouting routing,
            LlmApiProtocol protocol,
            @Nullable HttpServletResponse response,
            HttpHeaders incomingHeaders,
            byte[] body,
            @Nullable Consumer<byte[]> capture,
            Span span,
            ProxyCallsInFlight.Call call,
            CallRow row,
            Instant absorbUntil) {
        ProxyRouting.BilledAttempt attempt = routing.attempt();
        if (!routingService.ownsAttempt(routing)) {
            return refusals.of(HttpStatus.CONFLICT, ProxyRefusal.ATTEMPT_ENDED, "This turn attempt has ended");
        }

        ResponseEntity<String> beforeWait = refusals.policy(routing);
        if (beforeWait != null) return beforeWait;

        HttpStatus spendingRefusal = HttpStatus.TOO_MANY_REQUESTS;
        // Before any credential is resolved or the network touched. Never interrupts a live stream.
        if (accounting.refuseForBudget(routing)) {
            return refusals.of(
                    spendingRefusal,
                    accounting.budgetRefusal(routing),
                    ProxyAccounting.budgetReachedMessage(routing.connectionScope()));
        }

        LlmModelResolver.ProxyCredential credential;
        // A draft and a person's own question have no workspace: the operator chose their instance model.
        if (attempt.sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT || attempt.personal() != null) {
            var instance = resolver.resolveInstanceModel(Objects.requireNonNull(routing.modelId()));
            credential = instance != null && Objects.equals(instance.ref().connectionId(), routing.connectionId())
                    ? instance.credential()
                    : null;
        } else if (attempt.sourceType() == UsageSourceType.PROBE) {
            credential = resolver.resolveProbeCredential(new LlmModelResolver.ConnectionRef(
                    routing.connectionScope(), routing.connectionId(), routing.modelId(), routing.workspaceId()));
        } else {
            credential = resolver.resolveProxyCredential(new LlmModelResolver.ConnectionRef(
                    routing.connectionScope(), routing.connectionId(), routing.modelId(), routing.workspaceId()));
        }
        if (credential == null) {
            accounting.recordError(routing.apiProtocol());
            return ResponseEntity.status(502).body("The configured model is not available");
        }
        if (!routing.apiProtocol().equals(credential.apiProtocol())) {
            accounting.recordError(routing.apiProtocol());
            return ResponseEntity.status(502).body("The configured model protocol changed");
        }

        try {
            requestPolicy.validateTarget(credential.baseUrl());
        } catch (IllegalArgumentException e) {
            accounting.recordError(routing.apiProtocol());
            return ResponseEntity.status(502).body("Upstream target not permitted");
        }

        PreparedBody prepared = ProxyRequestBody.prepare(
                objectMapper,
                body,
                credential.upstreamModelId(),
                protocol,
                routing.outputLimit(),
                attempt.sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT);
        if (prepared == null) return ResponseEntity.badRequest().body("Request body must be a JSON object");

        URI upstreamUri;
        try {
            upstreamUri = buildUpstreamUri(credential.baseUrl(), protocol);
        } catch (IllegalArgumentException e) {
            accounting.recordError(routing.apiProtocol());
            return ResponseEntity.status(502).body("Invalid upstream configuration");
        }

        var model = new LlmModelResolver.ConnectionRef(
                routing.connectionScope(), routing.connectionId(), routing.modelId(), routing.workspaceId());
        var caller = new LlmCallPermits.Caller(
                routing.workspaceId(), routing.sourceId(), attempt.number(), model, row.sessionRank());
        BooleanSupplier attemptEnded = () -> !routingService.ownsAttempt(routing);
        LlmCallPermits.Permit poolPermit = callPermits.acquire(
                credential.callPoolId(), routingService.band(routing), caller, attemptEnded, routing.workDeadline());
        if (poolPermit == null) {
            return refusals.of(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ProxyRefusal.CAPACITY,
                    "The model capacity was unavailable before this attempt ended.");
        }
        ProxyTransportClosure transports = new ProxyTransportClosure();
        try {
            // A wait for capacity can outlast the check above, while other calls of the workspace settle.
            if (accounting.refuseForBudget(routing)) {
                return refusals.of(
                        spendingRefusal,
                        accounting.budgetRefusal(routing),
                        ProxyAccounting.budgetReachedMessage(routing.connectionScope()));
            }
            LlmConnectionHealth.Permit permit = health.acquire(routing.connectionScope(), routing.connectionId());
            if (permit == null) {
                accounting.recordError(routing.apiProtocol());
                call.failed(new ModelCallFailure(UPSTREAM_PAUSED, null));
                row.paused(credential.upstreamModelId());
                return errors.providerError(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        UPSTREAM_PAUSED,
                        "the model provider failed repeatedly, so Hephaestus waits up to "
                                + LlmConnectionHealth.OPEN_FOR.toSeconds() + " seconds before it calls it again");
            }
            span.tag("gen_ai.request.model", credential.upstreamModelId());
            boolean reviewStream = requestsStream(prepared.body());
            boolean instanceCredential = routing.connectionScope() == UsageFundingSource.INSTANCE;
            // A review's stream runs until the attempt's deadline; these bounds free a silent provider's call sooner.
            Exchange exchange = new Exchange(
                    upstreamUri,
                    UpstreamHeaders.of(incomingHeaders, credential),
                    attempt.sourceType() == UsageSourceType.CONVERSATION_TURN || reviewStream ? silenceBounds : null,
                    attempt.sourceType() == UsageSourceType.REVIEW_JOB && reviewStream ? protocol : null,
                    poolPermit.revoked(),
                    transports,
                    routingService.sendFence(routing),
                    headers -> callPermits.learning().served(poolPermit, headers, instanceCredential));
            ProxyStreamUsageTap tap = new ProxyStreamUsageTap(objectMapper, protocol);
            tap.onFirstContent(waited -> callPermits.learning().firstToken(poolPermit, waited, instanceCredential));
            // Both requests below share the attempt's one deadline; the second one does not get a new window.
            Instant deadline = routing.workDeadline();
            if (workTimeOver(routing)) {
                permit.released();
                return refusals.of(HttpStatus.FORBIDDEN, ProxyRefusal.WORK_TIME, WORK_TIME_OVER);
            }
            if (poolPermit.isRevoked()) {
                permit.released();
                return capacityLeaseEnded(call);
            }
            try {
                // The rechecks, after every wait.
                ResponseEntity<String> refused = refusals.atDispatch(routing);
                if (refused != null) {
                    permit.released();
                    return refused;
                }
                row.sending(credential.upstreamModelId());
            } catch (StepRefused refused) {
                permit.released();
                return refusals.of(
                        HttpStatus.FORBIDDEN, ProxyRefusal.STEP_REFUSED, "The review step or its practice is invalid.");
            } catch (ProxyCallLedger.ClaimLost lost) {
                permit.released();
                return refusals.of(HttpStatus.CONFLICT, ProxyRefusal.ATTEMPT_ENDED, ProxyAttempt.ATTEMPT_ENDED);
            } catch (ProxyCallLedger.PersonalRefused refused) {
                permit.released();
                // The body is the grant's reason, which the in-process caller reads; the grant counts it itself.
                return refusals.of(HttpStatus.FORBIDDEN, ProxyRefusal.PERSONAL_NOT_GRANTED, refused.reason.name());
            } catch (ProxyCallLedger.BudgetHeld held) {
                permit.released();
                if (held.refusal == ProxyRefusal.PRACTICE_BUDGET)
                    return refusals.of(
                            HttpStatus.FORBIDDEN,
                            held.refusal,
                            "A practice has reached the gateway limit for calls or tokens.");
                if (held.purse == null)
                    return refusals.of(spendingRefusal, held.refusal, "The report draft allowance is unavailable.");
                accounting.budgetHeld(held.purse, routing.workspaceId());
                // A turn at unknown rates is instance-funded even on an own-provider route.
                if (routing.workspaceId() != null)
                    return refusals.of(
                            spendingRefusal,
                            held.refusal,
                            held.reason == LlmBudgetHold.NOT_CHOSEN
                                    ? held.purse.budgetNotChosenMessage()
                                    : ProxyAccounting.budgetReachedMessage(held.purse));
                if (attempt.sourceType() == UsageSourceType.PROBE)
                    return refusals.of(
                            spendingRefusal,
                            held.refusal,
                            "The installation budget blocked this test. Check AI models → Usage and budget.");
                accounting.refused(held.refusal);
                return errors.providerError(
                        spendingRefusal,
                        "draft_budget",
                        "The installation budget blocked this draft.",
                        held.refusal.name());
            } catch (RuntimeException failure) {
                // The call never reached its provider, so the provider's health takes no failure from it.
                permit.released();
                throw failure;
            }
            UpstreamResult upstream;
            boolean rechecking = false;
            try {
                // The row is open, but no byte has left: a refusal here keeps no cost bound against the purse.
                if (workTimeOver(routing)) {
                    permit.released();
                    row.notSent();
                    return refusals.of(HttpStatus.FORBIDDEN, ProxyRefusal.WORK_TIME, WORK_TIME_OVER);
                }
                if (poolPermit.isRevoked()) {
                    permit.released();
                    row.notSent();
                    return capacityLeaseEnded(call);
                }
                upstream =
                        callUpstream(exchange, prepared.body(), span, response, tap, capture, deadline, reviewStream);
                if (rejectedOurUsageRequest(upstream, prepared)) {
                    // Asking for usage is OUR addition, so refusing it must cost the caller nothing.
                    row.answeredWithError();
                    log.info(
                            "Upstream rejected stream_options.include_usage for principal {}; retrying without it — "
                                    + "this call's tokens will not be metered",
                            routing.principalDescription());
                    accounting.recordStreamUsageUnsupported(routing.apiProtocol());
                    if (workTimeOver(routing)) {
                        permit.released();
                        return refusals.of(HttpStatus.FORBIDDEN, ProxyRefusal.WORK_TIME, WORK_TIME_OVER);
                    }
                    if (!callPermits.beforeRetry(poolPermit, () -> !routingService.ownsAttempt(routing), deadline)) {
                        permit.released();
                        return refusals.of(
                                HttpStatus.SERVICE_UNAVAILABLE,
                                ProxyRefusal.CAPACITY,
                                "Model capacity is unavailable for this retry.");
                    }
                    // The rechecks, after every wait.
                    rechecking = true;
                    ResponseEntity<String> refused = refusals.atDispatch(routing);
                    rechecking = false;
                    if (refused != null) {
                        permit.released();
                        return refused;
                    }
                    row.sending(credential.upstreamModelId());
                    upstream = callUpstream(
                            exchange,
                            prepared.withoutUsageRequestOrBody(),
                            span,
                            response,
                            tap,
                            capture,
                            deadline,
                            reviewStream);
                }
            } catch (Exception e) {
                if (e instanceof ProxyRoutingService.ModelRequestRefused refused) {
                    permit.released();
                    row.notSent();
                    if (refused.busy()) return refusals.busy();
                    if (routingService.decidesAtSend(routing)) {
                        // The fence said only that the call may not go. This asks for the reason that the run records.
                        // It never lets the call go: when nothing refuses any more, the caller asks again.
                        ResponseEntity<String> reason = refusals.now(routing);
                        return reason == null ? refusals.busy() : reason;
                    }
                    return refusals.of(HttpStatus.CONFLICT, ProxyRefusal.ATTEMPT_ENDED, ProxyAttempt.ATTEMPT_ENDED);
                }
                if (e instanceof FenceFailed failed) {
                    // No byte left, so the provider's health takes no failure from it and the row keeps no cost bound.
                    permit.released();
                    row.notSent();
                    log.warn(
                            "The last check before a model request failed for principal {}: reason={}",
                            routing.principalDescription(),
                            failed.failure.getClass().getSimpleName());
                    return ResponseEntity.status(502).body("The server could not check whether this call may go.");
                }
                if (rechecking) {
                    // The retry failed before it left, so the provider's health takes no failure from it.
                    permit.released();
                    throw e;
                }
                boolean unsent = ProxyStreamingUtils.neverConnected(e);
                if (unsent) row.notSent();
                // Only a failure before a stream's head reaches here, so nothing has been written to the client.
                if (attempt.sourceType() == UsageSourceType.PROBE) permit.released();
                else permit.failed(e);
                Bounds bounds = exchange.bounds();
                poolPermit.outcome(bounds != null && ProxyStreamingUtils.readTimedOut(e) ? "stalled" : "error");
                if (bounds != null && ProxyStreamingUtils.readTimedOut(e)) {
                    callPermits.learning().unanswered(poolPermit, true, tap.sinceSent(), instanceCredential);
                    accounting.recordError(routing.apiProtocol());
                    accounting.recordUpstreamStalled(routing.apiProtocol());
                    String stall =
                            FIRST_BYTE_STALLED.formatted(bounds.firstByte().toSeconds());
                    if (!routing.conversationTurn())
                        log.warn("LLM upstream stalled for principal {}: {}", routing.principalDescription(), stall);
                    call.failed(new ModelCallFailure(UPSTREAM_STALLED, null));
                    return ProxyStallErrors.unanswered(
                            errors.providerError(HttpStatus.GATEWAY_TIMEOUT, UPSTREAM_STALLED, stall));
                }
                // An anonymous class has no simple name.
                String failure = e.getClass().getSimpleName();
                call.failed(
                        new ModelCallFailure(failure.isEmpty() ? e.getClass().getName() : failure, null));
                if (e instanceof WebClientRequestException) {
                    // A read timeout before the head reaches the provider and hears nothing back: it stalled.
                    if (!routing.conversationTurn() && ProxyStreamingUtils.readTimedOut(e))
                        log.warn(
                                "LLM upstream stalled for principal {}: {}",
                                routing.principalDescription(),
                                READ_STALLED);
                    else if (!routing.conversationTurn())
                        log.warn(
                                "LLM upstream unreachable for principal {}: reason={}",
                                routing.principalDescription(),
                                e.getClass().getSimpleName());
                    accounting.recordError(routing.apiProtocol());
                    ResponseEntity<String> unreachable =
                            ResponseEntity.status(502).body("Upstream provider unreachable");
                    return unsent ? unreachable : ProxyStallErrors.unanswered(unreachable);
                }
                if (!routing.conversationTurn())
                    log.warn(
                            "LLM upstream request failed for principal {}: reason={}",
                            routing.principalDescription(),
                            e.getClass().getSimpleName());
                accounting.recordError(routing.apiProtocol());
                // The work deadline is answered as such; any other failure as before.
                if (workTimeOver(routing))
                    return refusals.of(HttpStatus.FORBIDDEN, ProxyRefusal.WORK_TIME, WORK_TIME_OVER);
                ResponseEntity<String> failed = ResponseEntity.status(502).body("Upstream request failed");
                return unsent ? failed : ProxyStallErrors.unanswered(failed);
            }

            if (upstream == null) {
                // The call lost its place in the pool, also at its attempt's end, before the provider answered.
                poolPermit.outcome("cancelled");
                permit.released();
                accounting.recordError(routing.apiProtocol());
                call.failed(new ModelCallFailure(CAPACITY_LEASE_ENDED, null));
                // Without the code, which would end a conversation turn: the provider sent nothing, so the client may
                // ask again.
                return ProxyStallErrors.unanswered(ResponseEntity.status(502).body(CAPACITY_LEASE_ENDED_MESSAGE));
            }
            poolPermit.outcome(outcome(upstream, tap, protocol));
            resolver.answered(model, credential, upstream.status());
            if (upstream.status() >= 200 && upstream.status() < 300) poolPermit.served(instanceCredential);
            else row.answeredWithError();
            StreamOutcome ended = upstream.streamOutcome();
            boolean capacityLeaseEnded = poolPermit.isRevoked();
            boolean unansweredReviewStall = exchange.reviewProtocol() != null
                    && ended == StreamOutcome.UPSTREAM_IDLE
                    && upstream.status() >= 200
                    && upstream.status() < 300
                    && !tap.hasContent();
            if (ended != null
                    && upstream.status() >= 200
                    && upstream.status() < 300
                    && (tap.unanswered() || unansweredReviewStall)
                    && !capacityLeaseEnded) {
                // The provider ended the stream or went silent; otherwise the caller ended it.
                boolean providerEnded = ended == StreamOutcome.COMPLETED
                        || ended == StreamOutcome.UPSTREAM_IDLE
                        || ended == StreamOutcome.STREAM_FAILED;
                // The silence bound is the one that cuts the call: a provider that sends only comments never trips it.
                Bounds silence = exchange.bounds();
                boolean stoppedAnswering = providerEnded
                        || (silence != null && tap.sinceSent() >= silence.idle().toNanos());
                callPermits.learning().unanswered(poolPermit, stoppedAnswering, tap.sinceSent(), instanceCredential);
            }
            // A spent account says nothing about capacity, so it slows no other call and leaves the limit alone.
            if (LlmPoolLearning.throttles(upstream.status()) && !LlmPoolLearning.spentAccount(upstream.body())) {
                Duration asked = callPermits
                        .learning()
                        .throttled(poolPermit, upstream.status(), upstream.headers(), instanceCredential);
                // A person's own call is sent once: its runner decides whether to ask again.
                if (attempt.sourceType() != UsageSourceType.PRODUCT_FEEDBACK_DRAFT
                        && attempt.sourceType() != UsageSourceType.PROBE
                        && attempt.personal() == null
                        && asked != null
                        && routingService.ownsAttempt(routing)
                        && absorbs(upstream, asked, absorbUntil)) {
                    // This answer says the provider is busy, not that it fails, so the breaker hears nothing of it.
                    permit.released();
                    poolPermit.absorbed();
                    return new AskAgain();
                }
            }
            // Report revocation in the stream; buffered responses still settle health and usage below.
            if (capacityLeaseEnded && ended != null && response != null) {
                call.failed(new ModelCallFailure(CAPACITY_LEASE_ENDED, null));
                errors.writeErrorFrame(response, protocol, CAPACITY_LEASE_ENDED, CAPACITY_LEASE_ENDED_MESSAGE);
            }
            if (attempt.sourceType() == UsageSourceType.PROBE) {
                // Capability probes have their own deadline and may exercise unsupported model features.
                permit.released();
            } else {
                ProxyStallErrors.judge(upstream, permit);
            }
            Bounds bounds = exchange.bounds();
            String stall = null;
            if (bounds != null && ended == StreamOutcome.UPSTREAM_IDLE && !capacityLeaseEnded) {
                accounting.recordUpstreamStalled(routing.apiProtocol());
                if (unansweredReviewStall) {
                    call.failed(new ModelCallFailure(UPSTREAM_STALLED, null));
                }
                stall = unansweredReviewStall
                        ? "the model provider's stream timed out: it sent no model content for %d seconds"
                                .formatted(bounds.idle().toSeconds())
                        : STREAM_STALLED.formatted(bounds.idle().toSeconds());
                if (!routing.conversationTurn())
                    log.warn("LLM upstream stalled for principal {}: {}", routing.principalDescription(), stall);
            } else if (ended == StreamOutcome.TIMED_OUT
                    && attempt.sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT
                    && response != null) {
                errors.writeDraftDeadlineFrame(response, protocol);
            }
            if (ended != null) {
                ResponseEntity<?> settled = settleStream(
                        routing, attempt, row, span, upstream.status(), ended, tap, call, poolPermit, protocol);
                if (stall != null && response != null) {
                    // The runner may return immediately on a stall. Its retry decision reads the durable cause.
                    if (unansweredReviewStall) row.end();
                    errors.writeStallFrame(response, protocol, stall);
                }
                return settled;
            }
            boolean served = upstream.status() >= 200 && upstream.status() < 300;
            if (!served) {
                call.failed(new ModelCallFailure(UPSTREAM_STATUS, upstream.status()));
                logUnserved(routing, upstream.status());
                accounting.recordError(routing.apiProtocol());
            }
            // Measured now, not at the run's end, so an execution that dies still bills.
            if (upstream.body() != null && served) {
                ProxyTokenUsage usage = accounting.readUsage(attempt, protocol, upstream.body());
                row.measured(usage);
                tagUsage(span, usage);
                if (usage != null) {
                    poolPermit.tokens(usage);
                    poolPermit.settled(usage, protocol);
                }
            }
            return ResponseEntity.status(upstream.status())
                    .headers(upstream.headers())
                    .body(upstream.body());
        } finally {
            transports.releaseWhenClosed(poolPermit::close);
        }
    }

    /** The call lost its place in the pool before it was sent. */
    private ResponseEntity<String> capacityLeaseEnded(ProxyCallsInFlight.Call call) {
        call.failed(new ModelCallFailure(CAPACITY_LEASE_ENDED, null));
        return errors.providerError(HttpStatus.SERVICE_UNAVAILABLE, CAPACITY_LEASE_ENDED, CAPACITY_LEASE_ENDED_MESSAGE);
    }

    /**
     * The transport outcome and the provider's final usage report are independent.
     * The stream's status and bytes are the answer, so no body of our own follows.
     */
    private @Nullable ResponseEntity<?> settleStream(
            ProxyRouting routing,
            ProxyRouting.BilledAttempt attempt,
            CallRow row,
            Span span,
            int status,
            ProxyStreamingUtils.StreamOutcome outcome,
            ProxyStreamUsageTap tap,
            ProxyCallsInFlight.Call call,
            LlmCallPermits.Permit poolPermit,
            LlmApiProtocol protocol) {
        boolean served = status >= 200 && status < 300;
        if (!served) {
            call.failed(new ModelCallFailure(UPSTREAM_STATUS, status));
            logUnserved(routing, status);
        }
        span.tag("hephaestus.stream.outcome", outcome.name());
        if (outcome != ProxyStreamingUtils.StreamOutcome.COMPLETED) {
            recordSpanError(span, outcome.name());
            accounting.recordError(routing.apiProtocol());
            // Names the caller beside the outcome; the shared stream code knows neither.
            if (outcome != ProxyStreamingUtils.StreamOutcome.CLIENT_DISCONNECTED) {
                if (!routing.conversationTurn())
                    log.warn(
                            "LLM stream for principal {} ended with outcome={}",
                            routing.principalDescription(),
                            outcome);
                call.failed(new ModelCallFailure(outcome.name().toLowerCase(Locale.ROOT), status));
            }
        }
        if (served) {
            ProxyTokenUsage usage = tap.finalUsage();
            if (tap.hasMalformedUsage()) {
                accounting.recordMalformedUsage(attempt);
            } else if (usage == null) {
                accounting.recordMissingUsage(attempt);
            }
            row.measured(usage);
            if (usage != null) {
                tagUsage(span, usage);
                poolPermit.tokens(usage);
                poolPermit.settled(usage, protocol);
            }
        }
        return null;
    }

    private void logUnserved(ProxyRouting routing, int status) {
        // The sandbox only sees "error" from its model client; the trace carries the status on the
        // span and this is its log-side counterpart, for an operator reading logs rather than
        // traces. Status and principal only: the body can quote the request.
        if (!routing.conversationTurn())
            log.warn(
                    "LLM upstream answered a call for principal {} with status={}",
                    routing.principalDescription(),
                    status);
    }

    /**
     * How long the provider of a conversation turn's call, or of a review's stream, may send nothing. A provider can
     * queue a request before it sends its response headers, so the first byte gets its own, longer bound. The turn's or
     * the attempt's deadline bounds both: its stop cancels the call.
     *
     * @param firstByte until the response headers
     * @param idle between two reads of the response body; an SSE comment counts
     */
    record Bounds(Duration firstByte, Duration idle) {}

    /**
     * One upstream call.
     *
     * @param bounds the silence the call is cut after; {@code null} for the client's own read bound,
     *     whose timeout is a plain upstream failure
     * @param reviewProtocol the protocol of a review stream that must start supplying
     *     model content within the idle interval
     * @param cancelled completes when the attempt's end cancels the call
     * @param served takes the head of a served response, on the transport's event loop
     */
    private record Exchange(
            URI uri,
            HttpHeaders headers,
            @Nullable Bounds bounds,
            @Nullable LlmApiProtocol reviewProtocol,
            Mono<Void> cancelled,
            ProxyTransportClosure transports,
            @Nullable Consumer<Runnable> admitSend,
            Consumer<HttpHeaders> served) {
        @Override
        public String toString() {
            return "Exchange[uri=" + uri + ", headers=***, bounds=" + bounds + ", reviewProtocol=" + reviewProtocol
                    + "]";
        }
    }

    /**
     * One upstream exchange, run on this request thread, which alone writes the servlet response. With a work deadline,
     * the whole exchange — waiting for the head, the body, and a stream — ends by the deadline; a review's stream may
     * use all of the attempt's remaining time while its provider keeps sending, and ends on the exchange's
     * {@code bounds} when it goes silent. Every other call of a review also keeps the proxy's own ceiling. A
     * conversation turn has no work deadline: its call ends on its {@code bounds}, when the turn ends, or at the turn
     * ceiling.
     *
     * @return {@code null} when the attempt's end cancelled the call before the provider answered
     */
    private @Nullable UpstreamResult callUpstream(
            Exchange exchange,
            byte[] outgoingBody,
            Span span,
            @Nullable HttpServletResponse response,
            ProxyStreamUsageTap tap,
            @Nullable Consumer<byte[]> capture,
            @Nullable Instant deadline,
            boolean reviewStream) {
        Duration limit = exchangeWait(deadline, reviewStream, now());
        tap.sending();
        span.event("upstream.request");
        Bounds bounds = exchange.bounds();
        var request = webClient
                .method(HttpMethod.POST)
                .uri(exchange.uri())
                .attribute(ModelEgressConfig.PROXY_CALL, ModelEgressConfig.PROXY_MARK)
                .headers(headers -> {
                    headers.clear();
                    headers.addAll(exchange.headers());
                });
        var transport = exchange.transports().begin();
        request = request.httpRequest(client -> {
            HttpClientRequest nativeRequest = client.getNativeRequest();
            if (nativeRequest instanceof Connection opened) transport.connected(opened);
            else throw new IllegalStateException("The model transport must expose its connection lifecycle");
            if (bounds != null) nativeRequest.responseTimeout(bounds.firstByte());
        });
        AtomicBoolean cancelled = new AtomicBoolean();
        Mono<Void> stop = exchange.cancelled().doOnSuccess(_ -> cancelled.set(true));
        UnaryOperator<Flux<DataBuffer>> body = bounds == null
                ? stream -> stream.takeUntilOther(stop)
                // Each data buffer is a read, so a keep-alive comment counts as a sign of life.
                : stream -> ProxyStreamingUtils.endingWhenIdle(stream.takeUntilOther(stop), bounds.idle());
        AtomicBoolean answered = new AtomicBoolean();
        AtomicBoolean cancelledFirst = new AtomicBoolean();
        AtomicReference<ProxyRoutingService.@Nullable ModelRequestRefused> sendRefused = new AtomicReference<>();
        AtomicBoolean handedOff = new AtomicBoolean();
        AtomicReference<@Nullable FenceFailed> fenceFailed = new AtomicReference<>();
        var admit = exchange.admitSend();
        var sending = admit == null
                ? request.bodyValue(outgoingBody)
                : request.contentLength(outgoingBody.length)
                        .body((output, _) -> output.writeWith(Mono.<DataBuffer>create(sink -> {
                            // Reactor Netty's single-buffer send hands the whole request to the connected channel
                            // synchronously on emission. The database check runs off the transport event loop.
                            Thread.ofVirtual().name("model-send").start(() -> {
                                try {
                                    admit.accept(() -> {
                                        handedOff.set(true);
                                        sink.success(output.bufferFactory().wrap(outgoingBody));
                                    });
                                } catch (RuntimeException failure) {
                                    // A pooled connection can report its close before the request-body error.
                                    if (failure instanceof ProxyRoutingService.ModelRequestRefused refused)
                                        sendRefused.set(refused);
                                    else if (!handedOff.get()) fenceFailed.set(new FenceFailed(failure));
                                    sink.error(failure);
                                }
                            });
                        })));
        var parts = sending.exchangeToFlux(upstream -> {
                    answered.set(true);
                    tap.answered(upstream.statusCode().is2xxSuccessful());
                    // A stream's end comes minutes later, when these numbers are old.
                    if (upstream.statusCode().is2xxSuccessful())
                        exchange.served().accept(upstream.headers().asHttpHeaders());
                    // No cap on a stream's body: it would cut a conversation answer that keeps writing, and the
                    // exchange's
                    // limit bounds every call.
                    // The refusal reason that a caller reads comes from this gateway's own checks.
                    var responseParts = ProxyStreamingUtils.parts(upstream, null, body)
                            .doOnNext(part -> {
                                if (part instanceof ProxyStreamingUtils.Head head) {
                                    head.headers().remove(REFUSAL_HEADER);
                                    head.headers().remove(UNANSWERED_HEADER);
                                }
                            });
                    LlmApiProtocol reviewProtocol = exchange.reviewProtocol();
                    if (reviewProtocol != null
                            && bounds != null
                            && upstream.statusCode().is2xxSuccessful()
                            && upstream.headers()
                                    .contentType()
                                    .filter(MediaType.TEXT_EVENT_STREAM::isCompatibleWith)
                                    .isPresent()) {
                        return ProxyStreamUsageTap.endingBeforeFirstContent(
                                responseParts, objectMapper, reviewProtocol, bounds.idle());
                    }
                    return responseParts;
                })
                // Before the response, a cancel drops the exchange; after it, the body stops and the stream ends.
                .takeUntilOther(stop.then(Mono.defer(() -> {
                    if (answered.get()) return Mono.never();
                    cancelledFirst.set(true);
                    return Mono.just(Boolean.TRUE);
                })));
        boolean completed = false;
        try {
            UpstreamResult result =
                    ProxyStreamingUtils.forward(parts, limit, response, capture == null ? tap : both(tap, capture));
            var refused = sendRefused.get();
            if (refused != null) throw new ProxyRoutingService.ModelRequestRefused(refused.busy());
            var failed = fenceFailed.get();
            if (failed != null) throw failed;
            completed = !cancelled.get()
                    && (result.streamOutcome() == null || result.streamOutcome() == StreamOutcome.COMPLETED);
            return cancelled.get() && !result.streamed() ? null : result;
        } catch (RuntimeException failure) {
            var refused = sendRefused.get();
            if (refused != null && !(failure instanceof ProxyRoutingService.ModelRequestRefused)) {
                throw new ProxyRoutingService.ModelRequestRefused(refused.busy(), failure);
            }
            var failed = fenceFailed.get();
            if (failed != null) {
                if (failed != failure) failed.addSuppressed(failure);
                throw failed;
            }
            if (failure instanceof IllegalStateException && cancelledFirst.get()) return null;
            throw failure;
        } finally {
            transport.finish(completed);
        }
    }

    /**
     * How long one exchange may wait. A conversation turn's call, which has no work deadline, waits until a minute past
     * the turn ceiling, so the turn's own deadline stop comes first and names the cause. A review's
     * stream gets the attempt's remaining work time, however long; every other call of the attempt the shorter of
     * that and the proxy's own ceiling.
     */
    static Duration exchangeWait(@Nullable Instant deadline, boolean reviewStream, Instant now) {
        if (deadline == null) return ModelAssignmentLimits.CONVERSATION_CALL_CEILING;
        Duration ceiling = BLOCK_TIMEOUT.plus(ProxyStreamingUtils.DEFAULT_SSE_TIMEOUT);
        Duration remaining = ProxyStreamingUtils.remainingUntil(deadline, now);
        return reviewStream || remaining.compareTo(ceiling) < 0 ? remaining : ceiling;
    }

    /** Feeds both: a usage tap that fails on a chunk does not keep that chunk from the capture. */
    private static Consumer<byte[]> both(Consumer<byte[]> tap, Consumer<byte[]> capture) {
        return chunk -> {
            try {
                tap.accept(chunk);
            } finally {
                capture.accept(chunk);
            }
        };
    }

    private boolean requestsStream(byte[] body) {
        try {
            return objectMapper.readTree(body).path("stream").asBoolean(false);
        } catch (RuntimeException unreadable) {
            return false;
        }
    }

    /** Whether the job attempt's work time is over. A conversation turn has no work deadline. */
    private static boolean workTimeOver(ProxyRouting routing) {
        Instant deadline = routing.workDeadline();
        return deadline != null && !now().isBefore(deadline);
    }

    /**
     * The time on the clock of the parallel scheduler, which also runs the timer that ends an exchange at its work
     * deadline. A check of the deadline and the timer that enforces it thus read one clock.
     */
    private static Instant now() {
        return Instant.ofEpochMilli(Schedulers.parallel().now(TimeUnit.MILLISECONDS));
    }

    // Not 429 or 5xx, so neither the runner nor a model client asks again; the words avoid what retry classifiers read.
    /**
     * How a call that reached its provider ended, by the provider's status, the stream's end and the model's own stop
     * reason. A served stream without content becomes {@code unanswered} when its permit closes.
     */
    private String outcome(UpstreamResult upstream, ProxyStreamUsageTap tap, LlmApiProtocol protocol) {
        if (upstream.status() < 200 || upstream.status() >= 300) return "error";
        StreamOutcome stream = upstream.streamOutcome();
        if (stream == null) {
            byte[] body = upstream.body();
            if (body == null) return "completed";
            try {
                // Read apart from the usage, which a buffered answer's accounting parses for itself.
                return ModelStopReason.outcome(ModelStopReason.of(objectMapper.readTree(body), protocol));
            } catch (RuntimeException unreadable) {
                return "completed";
            }
        }
        return switch (stream) {
            case COMPLETED -> ModelStopReason.outcome(tap.stopReason());
            case CLIENT_DISCONNECTED -> "cancelled";
            case TIMED_OUT, UPSTREAM_IDLE -> "stalled";
            case STREAM_FAILED -> "error";
        };
    }

    /** As {@link ProxyRefusals#policy}, for a recorded answer served again: its tool calls could still publish. */
    @Nullable
    ResponseEntity<String> replayRefusal() {
        return refusals.policy(authenticatedRouting());
    }

    /** Narrow on purpose: a blanket retry on 4xx would double every bad request the runner makes. */
    private static boolean rejectedOurUsageRequest(@Nullable UpstreamResult upstream, PreparedBody prepared) {
        if (upstream == null || prepared.withoutUsageRequest() == null) return false;
        if (upstream.status() != 400 && upstream.status() != 422) return false;
        byte[] body = upstream.body();
        return body != null && new String(body, StandardCharsets.UTF_8).contains("stream_options");
    }

    private static @Nullable ResponseEntity<String> validateSafeSurface(HttpServletRequest request) {
        if (!"POST".equals(request.getMethod()))
            return ResponseEntity.status(405).body("Method not allowed");
        // The native Anthropic SDK adds this fixed hint even to the GA Messages operation.
        boolean nativeSdkHint = "/internal/llm/v1/messages".equals(request.getRequestURI())
                && "beta=true".equals(request.getQueryString());
        if (request.getQueryString() != null && !nativeSdkHint)
            return ResponseEntity.badRequest().body("Query parameters are not allowed");
        return null;
    }

    private @Nullable ResponseEntity<String> validateJsonObject(byte[] body) {
        try {
            if (!objectMapper.readTree(body).isObject()) {
                return ResponseEntity.badRequest().body("Request body must be a JSON object");
            }
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Request body must be valid JSON");
        }
        return null;
    }

    static URI buildUpstreamUri(String baseUrl, LlmApiProtocol protocol) {
        return URI.create(baseUrl.strip().replaceAll("/+$", "") + protocol.upstreamPath());
    }

    private ProxyRouting authenticatedRouting() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JobTokenAuthentication tokenAuthentication) {
            return routingService.resolve(tokenAuthentication.getPrincipal());
        }
        throw new IllegalStateException("Expected JobTokenAuthentication on security context");
    }

    // OTel GenAI input includes cache tokens; search units have no standard token attribute.
    private static void tagUsage(Span span, @Nullable ProxyTokenUsage usage) {
        if (usage == null) return;
        span.tag("gen_ai.usage.input_tokens", usage.promptTokens());
        span.tag("gen_ai.usage.output_tokens", usage.outputTokens());
    }

    private static void recordSpanError(Span span, String errorType) {
        // The original exception may contain provider content or credentials. Only a bounded failure
        // classification is exported; Micrometer's error API also sets the underlying OTLP status.
        span.error(new IllegalStateException(errorType));
        span.tag("error.type", errorType);
    }
}
