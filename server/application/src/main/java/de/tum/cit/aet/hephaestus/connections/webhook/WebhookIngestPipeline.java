package de.tum.cit.aet.hephaestus.connections.webhook;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetricNames;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandlerResolver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.connections.inbox.WebhookEventFilter;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Inbound webhook pipeline of every provider: verify → derive → check for a handler → store.
 *
 * <p>Verification can short-circuit with {@code RespondImmediately} (Slack {@code url_verification}); on
 * {@code Verified} the pipeline takes the subject and the delivery key from the route that the check proved and checks
 * whether a handler reads it. For a delivery with a handler, it answers 202 after {@link ProviderEventReceiver}
 * returns, and 503 when PostgreSQL cannot store it. A delivery with no handler gets 202 without an inbox write. A
 * verifier that throws ends the request with 500 and stores nothing.
 *
 * <p>At each address that the ingress chain opens, a delivery to a wrong route and a delivery that the check refuses get
 * the same answer: 401 with {@code "invalid"}. What failed — a missing secret, a signature mismatch, an old timestamp — is
 * logged server-side only; echoing it would hand attacker probes a side channel into the signing scheme.
 */
@Component
@ConditionalOnServerRole
public class WebhookIngestPipeline {

    private static final Logger log = LoggerFactory.getLogger(WebhookIngestPipeline.class);

    static final String BUSY_REASON = "busy";
    static final String BUSY_RETRY_AFTER_SECONDS = "30";

    /** The verifier did not accept the delivery: usually no configured secret made its signature. */
    static final String UNVERIFIED_REASON = "unverified";

    /** Not {@link #UNVERIFIED_REASON}, on which an operator must act: the server replaces such a webhook by itself. */
    static final String EARLIER_VERSION_REASON = "earlier-version";

    private final Map<IntegrationKind, WebhookSignatureVerifier> verifiersByKind;
    private final Map<IntegrationKind, WebhookEventFilter> publishGatesByKind;

    private final ProviderEventReceiver receiver;
    private final ProviderEventHandlerResolver resolver;

    private final ObjectMapper objectMapper;
    private final WebhookInFlightBudget budget;
    private final MeterRegistry meterRegistry;

    public WebhookIngestPipeline(
            List<WebhookSignatureVerifier> verifiers,
            ProviderEventReceiver receiver,
            ProviderEventHandlerResolver resolver,
            ObjectMapper objectMapper,
            List<WebhookEventFilter> eventFilters,
            WebhookInFlightBudget budget,
            MeterRegistry meterRegistry) {
        this.budget = budget;
        this.meterRegistry = meterRegistry;
        this.verifiersByKind = verifiers.stream()
                .collect(Collectors.toUnmodifiableMap(WebhookSignatureVerifier::kind, Function.identity(), (a, b) -> {
                    throw new IllegalStateException("Duplicate WebhookSignatureVerifier for kind=" + a.kind());
                }));
        this.publishGatesByKind = eventFilters.stream()
                .collect(Collectors.toUnmodifiableMap(WebhookEventFilter::kind, Function.identity(), (a, b) -> {
                    throw new IllegalStateException("Duplicate WebhookEventFilter for kind=" + a.kind());
                }));
        this.receiver = receiver;
        this.resolver = resolver;
        this.objectMapper = objectMapper;
        // Exists from the start, so that the alert on it also counts the first refusal.
        verifiersByKind.keySet().forEach(this::unverified);
    }

    private Counter unverified(IntegrationKind kind) {
        return meterRegistry.counter(
                ConnectionMetricNames.WEBHOOK_REJECTED, "provider", kind.path(), "reason", UNVERIFIED_REASON);
    }

    /**
     * @param provider the first part of the address. The sender writes it, so it is only compared with the names of the
     *     adapters that verify a delivery.
     * @param path what follows it, as {@link WebhookRequest#path()} describes it
     */
    public ResponseEntity<?> handle(String provider, String path, HttpServletRequest req) throws IOException {
        String name = provider.toLowerCase(Locale.ROOT);
        for (IntegrationKind kind : verifiersByKind.keySet()) {
            if (kind.path().equals(name)) {
                byte[] body = req.getInputStream().readAllBytes();
                return handle(kind, new WebhookRequest(path, req.getQueryString(), body, readHeaders(req)));
            }
        }
        return refused();
    }

    /** For a provider that verifies its deliveries. */
    ResponseEntity<?> handle(IntegrationKind kind, WebhookRequest request) {
        WebhookSignatureVerifier verifier = verifiersByKind.get(kind);
        if (verifier == null) throw new IllegalArgumentException(kind + " has no webhook address");

        VerificationResult result;
        try {
            result = verifier.verify(request);
        } catch (RuntimeException e) {
            throw verifierFault(kind, e);
        }

        return switch (result) {
            case VerificationResult.Verified route -> publish(kind, request, route);
            case VerificationResult.RespondImmediately r -> respondImmediately(r);
            case VerificationResult.StaleTimestamp s -> {
                // A wrong clock on this server refuses each delivery of the provider this way.
                log.warn("Webhook rejected for kind={}: stale timestamp drift={}s", kind, s.driftSeconds());
                yield refused();
            }
            case VerificationResult.Invalid i -> {
                unverified(kind).increment();
                log.warn("Webhook rejected for kind={}: {}", kind, i.reason());
                yield refused();
            }
            case VerificationResult.EarlierVersion() -> {
                meterRegistry
                        .counter(
                                ConnectionMetricNames.WEBHOOK_REJECTED,
                                "provider",
                                kind.path(),
                                "reason",
                                EARLIER_VERSION_REASON)
                        .increment();
                log.info("Webhook rejected for kind={}: an earlier version registered this webhook", kind);
                yield refused();
            }
            case VerificationResult.MissingSignature() -> {
                log.debug("Webhook rejected for kind={}: no signature", kind);
                yield refused();
            }
        };
    }

    private static ResponseEntity<ProblemDetail> refused() {
        return problem(HttpStatus.UNAUTHORIZED, "invalid");
    }

    /**
     * A verifier returns a result for every request, so an exception is a fault of the server. The error advice answers
     * some types, such as {@link IllegalArgumentException}, with a client error, after which Hephaestus does not ask
     * GitHub to redeliver the event. It answers this type with 500. It also logs the exception, so this one shows
     * where the fault occurred and not its message, which can quote the unauthenticated body. The server log omits the
     * message of every exception, so the type of the fault has a line of its own.
     */
    private static IllegalStateException verifierFault(IntegrationKind kind, RuntimeException fault) {
        log.error(
                "Signature check failed for kind={}: {}", kind, fault.getClass().getName());
        var reported = new IllegalStateException("Signature check failed for kind=" + kind);
        reported.setStackTrace(fault.getStackTrace());
        return reported;
    }

    private ResponseEntity<?> publish(IntegrationKind kind, WebhookRequest request, VerificationResult.Verified route) {
        byte[] body = request.body();
        if (body.length <= WebhookInFlightBudget.SMALL_BODY_BYTES) {
            return publishHeld(kind, request, route);
        }
        try (WebhookInFlightBudget.Holding holding = budget.forPublishing()) {
            if (!holding.add(body.length * WebhookInFlightBudget.PUBLISH_HEAP_PER_BODY_BYTE)) {
                String provider = kind.path();
                meterRegistry
                        .counter(ConnectionMetricNames.WEBHOOK_REJECTED, "provider", provider, "reason", BUSY_REASON)
                        .increment();
                return busy();
            }
            return publishHeld(kind, request, route);
        }
    }

    private ResponseEntity<?> publishHeld(
            IntegrationKind kind, WebhookRequest request, VerificationResult.Verified route) {
        byte[] body = request.body();
        JsonNode payload;
        try {
            // Erasure reads the stored bytes as PostgreSQL UTF-8 text. Jackson's byte parser also accepts UTF-16/32.
            String json = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body))
                    .toString();
            if (json.indexOf('\0') >= 0) return invalidJson(kind);
            payload = objectMapper.readTree(json);
            if (!postgresJsonText(payload)) return invalidJson(kind);
        } catch (Exception e) {
            return invalidJson(kind);
        }

        String subject;
        String dedupId;
        try {
            subject = route.subject().apply(payload);
            dedupId = route.deliveryKey().get();
        } catch (IllegalArgumentException invalid) {
            meterRegistry
                    .counter(
                            ConnectionMetricNames.WEBHOOK_REJECTED,
                            "provider",
                            kind.path(),
                            "reason",
                            "invalid-event-route")
                    .increment();
            log.info("Refused webhook route: kind={}, reason=invalid-event-route", kind);
            return problem(HttpStatus.BAD_REQUEST, "invalid-event-route");
        }

        String provider = kind.path();
        if (resolver.dispatch(subject).isEmpty()) {
            meterRegistry
                    .counter(
                            ConnectionMetricNames.WEBHOOK_UNHANDLED,
                            "provider",
                            provider,
                            "event_type",
                            resolver.unhandledEventLabel(kind, subject))
                    .increment();
            return ResponseEntity.accepted().body(Map.of("status", "dropped"));
        }

        WebhookEventFilter filter = publishGatesByKind.get(kind);
        if (filter != null) {
            WebhookEventFilter.Decision decision;
            try {
                decision = filter.evaluate(payload, request.headers());
            } catch (DataAccessException e) {
                // The gate cannot read what it decides on: nothing is stored, and the provider retries.
                log.warn(
                        "Publish gate for kind={} unavailable: cause={}",
                        kind,
                        e.getClass().getName());
                return problem(HttpStatus.SERVICE_UNAVAILABLE, "gate-unavailable");
            }
            if (!decision.publish()) {
                log.info("Dropped {} webhook before it was stored: {}", kind, sanitizeForLog(decision.reason()));
                return ResponseEntity.accepted().body(Map.of("status", "dropped"));
            }
        }

        int stored;
        try {
            stored = receiver.receive(
                    kind, subject, dedupId, route.storedHeaders().apply(payload), body);
        } catch (DataAccessException | TransactionException e) {
            meterRegistry
                    .counter(ConnectionMetricNames.WEBHOOK_PUBLISH, "stream", provider, "outcome", "failure")
                    .increment();
            log.atError()
                    .addKeyValue("event.name", "webhook.publish.failed")
                    .log(
                            "Webhook not stored for kind={} subject={}: cause={}",
                            kind,
                            sanitizeForLog(subject),
                            e.getClass().getName());
            return problem(HttpStatus.SERVICE_UNAVAILABLE, "store-failed");
        }
        meterRegistry
                .counter(ConnectionMetricNames.WEBHOOK_PUBLISH, "stream", provider, "outcome", "success")
                .increment();
        log.info(
                "Stored {} webhook: subject={} dedupId={} events={}",
                kind,
                sanitizeForLog(subject),
                sanitizeForLog(dedupId),
                stored);
        return ResponseEntity.accepted().body(Map.of("status", "ok"));
    }

    private ResponseEntity<?> invalidJson(IntegrationKind kind) {
        meterRegistry
                .counter(
                        ConnectionMetricNames.WEBHOOK_REJECTED,
                        "provider",
                        kind.name().toLowerCase(Locale.ROOT),
                        "reason",
                        "invalid-json")
                .increment();
        log.info("Refused webhook body: kind={}, reason=invalid-json", kind);
        return problem(HttpStatus.BAD_REQUEST, "invalid-json");
    }

    private static boolean postgresJsonText(JsonNode node) {
        if (node.isString()) return StorableText.isStorable(node.asString());
        if (node.isObject()) {
            for (var field : node.properties()) {
                if (!StorableText.isStorable(field.getKey()) || !postgresJsonText(field.getValue())) return false;
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                if (!postgresJsonText(child)) return false;
            }
        }
        return true;
    }

    static ResponseEntity<ProblemDetail> busy() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, BUSY_RETRY_AFTER_SECONDS)
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, BUSY_REASON));
    }

    static ResponseEntity<ProblemDetail> problem(HttpStatus status, String detail) {
        return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, detail));
    }

    private ResponseEntity<?> respondImmediately(VerificationResult.RespondImmediately r) {
        var resp = ResponseEntity.status(r.statusCode()).contentType(MediaType.parseMediaType(r.contentType()));
        for (Map.Entry<String, String> h : r.headers().entrySet()) {
            resp = resp.header(h.getKey(), h.getValue());
        }
        return resp.body(r.body());
    }

    private static Map<String, String> readHeaders(HttpServletRequest req) {
        Map<String, String> headers = new LinkedHashMap<>();
        var names = req.getHeaderNames();
        if (names == null) return Collections.unmodifiableMap(headers);
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            headers.put(name, req.getHeader(name));
        }
        return Collections.unmodifiableMap(headers);
    }
}
