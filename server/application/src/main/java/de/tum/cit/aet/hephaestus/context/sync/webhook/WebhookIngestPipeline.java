package de.tum.cit.aet.hephaestus.context.sync.webhook;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxMetricNames;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception;
import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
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
import java.util.Optional;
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
 * {@code Verified} the pipeline takes the event and the delivery key that the adapter read and checks whether a handler
 * reads it. For a delivery with a handler, it answers 202 after {@link ProviderEventReceiver}
 * returns, and 503 when PostgreSQL cannot store it. A delivery with no handler gets 202 without an inbox write. An
 * adapter can ask for 200 without a body in place of each 202. A verifier that throws ends the request with 500 and
 * stores nothing.
 *
 * <p>The organization of the address is read only after the check, so a refused delivery asks the database nothing. A
 * verifier with {@link WebhookSignatureVerifier#readsStoredKey} is the exception. Row security then hides the
 * connections of every other organization from the lookup of the recipients.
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

    private final ProviderEventReceiver receiver;

    private final ObjectMapper objectMapper;
    private final WebhookInFlightBudget budget;
    private final MeterRegistry meterRegistry;
    private final OrganizationJobs organizations;

    public WebhookIngestPipeline(
            List<WebhookSignatureVerifier> verifiers,
            ProviderEventReceiver receiver,
            ObjectMapper objectMapper,
            WebhookInFlightBudget budget,
            MeterRegistry meterRegistry,
            OrganizationJobs organizations) {
        this.organizations = organizations;
        this.budget = budget;
        this.meterRegistry = meterRegistry;
        this.verifiersByKind = verifiers.stream()
                .collect(Collectors.toUnmodifiableMap(WebhookSignatureVerifier::kind, Function.identity(), (a, b) -> {
                    throw new IllegalStateException("Duplicate WebhookSignatureVerifier for kind=" + a.kind());
                }));
        // Without this, the server would accept each delivery of the provider and then drop it.
        List<IntegrationKind> unread = verifiersByKind.keySet().stream()
                .filter(kind -> !receiver.supports(kind))
                .sorted()
                .toList();
        if (!unread.isEmpty()) {
            throw new IllegalStateException("A WebhookSignatureVerifier without a SubjectParser for " + unread);
        }
        this.receiver = receiver;
        this.objectMapper = objectMapper;
        // Exists from the start, so that the alert on it also counts the first refusal.
        verifiersByKind.keySet().forEach(this::unverified);
    }

    private Counter unverified(IntegrationKind kind) {
        return meterRegistry.counter(
                InboxMetricNames.WEBHOOK_REJECTED, "provider", kind.path(), "reason", UNVERIFIED_REASON);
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
                return handle(
                        kind,
                        new WebhookRequest(path, req.getQueryString(), body, readHeaders(req)),
                        req.getServerName());
            }
        }
        return refused();
    }

    /** For a provider that verifies its deliveries. */
    ResponseEntity<?> handle(IntegrationKind kind, WebhookRequest request, String host) {
        WebhookSignatureVerifier verifier = verifiersByKind.get(kind);
        if (verifier == null) throw new IllegalArgumentException(kind + " has no webhook address");
        if (!verifier.readsStoredKey()) return handle(verifier, request, host);

        Optional<OrganizationContext> organization;
        try {
            organization = organizationAt(host);
        } catch (RuntimeException e) {
            throw verifierFault(kind, e);
        }
        if (organization.isEmpty()) return refused();
        return organization.orElseThrow().bind().call(() -> handle(verifier, request, host));
    }

    private Optional<OrganizationContext> organizationAt(String host) {
        return organizations.active().stream()
                .filter(organization -> organization.host().equalsIgnoreCase(host))
                .findFirst();
    }

    private ResponseEntity<?> handle(WebhookSignatureVerifier verifier, WebhookRequest request, String host) {
        IntegrationKind kind = verifier.kind();
        VerificationResult result;
        try {
            result = verifier.verify(request);
        } catch (RuntimeException e) {
            throw verifierFault(kind, e);
        }

        return switch (result) {
            case VerificationResult.Verified verified -> publish(kind, request, verified, host);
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
                                InboxMetricNames.WEBHOOK_REJECTED,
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

    private ResponseEntity<?> publish(
            IntegrationKind kind, WebhookRequest request, VerificationResult.Verified verified, String host) {
        byte[] body = request.body();
        if (body.length <= WebhookInFlightBudget.SMALL_BODY_BYTES) {
            return publishHeld(kind, request, verified, host);
        }
        try (WebhookInFlightBudget.Holding holding = budget.forPublishing()) {
            if (!holding.add(body.length * WebhookInFlightBudget.PUBLISH_HEAP_PER_BODY_BYTE)) {
                String provider = kind.path();
                meterRegistry
                        .counter(InboxMetricNames.WEBHOOK_REJECTED, "provider", provider, "reason", BUSY_REASON)
                        .increment();
                return busy();
            }
            return publishHeld(kind, request, verified, host);
        }
    }

    private ResponseEntity<?> publishHeld(
            IntegrationKind kind, WebhookRequest request, VerificationResult.Verified verified, String host) {
        var read = verified.content();
        byte[] content = read == null ? request.body() : read.get();
        JsonNode payload;
        try {
            // Erasure reads the stored bytes as PostgreSQL UTF-8 text. Jackson's byte parser also accepts UTF-16/32.
            String json = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString();
            if (json.indexOf('\0') >= 0) return invalidJson(kind);
            payload = objectMapper.readTree(json);
            if (!postgresJsonText(payload)) return invalidJson(kind);
        } catch (Exception e) {
            return invalidJson(kind);
        }

        VerifiedEvent event;
        String dedupId;
        try {
            event = verified.event().apply(payload);
            dedupId = verified.deliveryKey().get();
        } catch (IllegalArgumentException invalid) {
            meterRegistry
                    .counter(
                            InboxMetricNames.WEBHOOK_REJECTED, "provider", kind.path(), "reason", "invalid-event-route")
                    .increment();
            log.info("Refused webhook route: kind={}, reason=invalid-event-route", kind);
            return problem(HttpStatus.BAD_REQUEST, "invalid-event-route");
        }

        String subject = event.subject();
        String provider = kind.path();
        Reception reception;
        try {
            if (event.sender() instanceof VerifiedEvent.Installation) {
                // One app serves every organization, so the receiver visits each of them.
                reception = receiver.receive(kind, event, dedupId, content);
            } else {
                var organization = OrganizationContext.current().or(() -> organizationAt(host));
                if (organization.isEmpty()) {
                    log.info("Refused webhook address: kind={}, reason=no-organization", kind);
                    return refused();
                }
                reception =
                        organization.orElseThrow().bind().call(() -> receiver.receive(kind, event, dedupId, content));
            }
        } catch (DataAccessException | TransactionException e) {
            meterRegistry
                    .counter(WebhookMetricNames.PUBLISH, "stream", provider, "outcome", "failure")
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
        if (reception instanceof Reception.Unread(String eventType)) {
            meterRegistry
                    .counter(WebhookMetricNames.UNHANDLED, "provider", provider, "event_type", eventType)
                    .increment();
            return accepted(verified, "dropped");
        }
        int stored = ((Reception.Stored) reception).events();
        meterRegistry
                .counter(WebhookMetricNames.PUBLISH, "stream", provider, "outcome", "success")
                .increment();
        if (stored == 0) {
            log.info("{} webhook added no event: dedupId={}", kind, sanitizeForLog(dedupId));
            return accepted(verified, "ok");
        }
        log.info(
                "Stored {} webhook: subject={} dedupId={} events={}",
                kind,
                sanitizeForLog(subject),
                sanitizeForLog(dedupId),
                stored);
        return accepted(verified, "ok");
    }

    private static ResponseEntity<?> accepted(VerificationResult.Verified verified, String status) {
        return verified.bareAnswer()
                ? ResponseEntity.ok().build()
                : ResponseEntity.accepted().body(Map.of("status", status));
    }

    private ResponseEntity<?> invalidJson(IntegrationKind kind) {
        meterRegistry
                .counter(
                        InboxMetricNames.WEBHOOK_REJECTED,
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
