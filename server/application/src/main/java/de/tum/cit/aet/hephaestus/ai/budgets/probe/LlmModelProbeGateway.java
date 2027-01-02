package de.tum.cit.aet.hephaestus.ai.budgets.probe;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.ai.models.EgressPolicy;
import de.tum.cit.aet.hephaestus.ai.models.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallLimit;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent.CallUsage;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.ai.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import io.netty.channel.ChannelOption;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.net.ssl.SSLHandshakeException;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** An admin's synthetic model check. It has the egress rules, capacity, output limit and accounting of a model call. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
public class LlmModelProbeGateway {
    public static final int MAX_OUTPUT_TOKENS = 64;
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(15);
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;

    private final LlmModelResolver resolver;
    private final EgressPolicy egress;
    private final LlmAdmissionService admission;
    private final LlmUsageRecorder recorder;
    private final LlmBudgetService budgets;
    private final LlmCallPoolRepository pools;
    private final LlmUsageEventRepository ledger;
    private final RestoreHold restore;
    private final ObjectMapper mapper;
    private final WebClient client;
    private final ActorPlaces places;
    private final TransactionTemplate ownTransaction;

    LlmModelProbeGateway(
            LlmModelResolver resolver,
            EgressPolicy egress,
            LlmAdmissionService admission,
            LlmUsageRecorder recorder,
            LlmBudgetService budgets,
            LlmCallPoolRepository pools,
            LlmUsageEventRepository ledger,
            RestoreHold restore,
            WebClient.Builder clients,
            ObjectMapper mapper,
            ActorPlaces places,
            PlatformTransactionManager transactions) {
        this.resolver = resolver;
        this.egress = egress;
        this.admission = admission;
        this.recorder = recorder;
        this.budgets = budgets;
        this.pools = pools;
        this.ledger = ledger;
        this.restore = restore;
        this.mapper = mapper;
        this.places = places;
        this.ownTransaction = new TransactionTemplate(transactions);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // The resolver checks each address again when it connects, because a name can change after validation. No
        // redirect is followed: only the configured address was validated.
        this.client = clients.clientConnector(new ReactorClientHttpConnector(HttpClient.create()
                        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 10_000)
                        .resolver(egress.resolverGroup())
                        .followRedirect(false)))
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(MAX_RESPONSE_BYTES))
                .build();
    }

    /** Why a call stopped before it reached the provider. */
    public enum Refusal {
        BUDGET,
        CAPACITY,
        UNAVAILABLE
    }

    /** @param refusal {@code null} when the provider answered */
    public record Answer(int status, String body, @Nullable Refusal refusal) {
        public Answer(int status, String body) {
            this(status, body, null);
        }
    }

    /** The open row of the call, or the refusal that kept it closed. */
    private record Opening(@Nullable UUID call, @Nullable Answer refused) {}

    private static Opening refused(int status, Refusal refusal, String message) {
        return new Opening(null, new Answer(status, message, refusal));
    }

    /** The probe id groups the baseline and forced-choice calls; it names no workspace, run or action. */
    public Answer call(UUID probeId, LlmModelResolver.ConnectionRef model, LlmApiProtocol protocol, ObjectNode body) {
        var previous = MDC.getCopyOfContextMap();
        try {
            // A synthetic call has no run or review, including when an admin request inherited their context.
            MDC.remove(StructuredLogKeys.RUN_ID);
            MDC.remove(StructuredLogKeys.RUN_EPOCH);
            MDC.remove(StructuredLogKeys.SUBJECT_KEY);
            MDC.remove(StructuredLogKeys.REVIEW_ID);
            MDC.remove(StructuredLogKeys.JOB_ID);
            MDC.remove(StructuredLogKeys.JOB_ATTEMPT);
            if (model.workspaceId() == null) MDC.remove(StructuredLogKeys.WORKSPACE_ID);
            else MDC.put(StructuredLogKeys.WORKSPACE_ID, model.workspaceId().toString());
            return send(probeId, model, protocol, body);
        } finally {
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
    }

    private Answer send(UUID probeId, LlmModelResolver.ConnectionRef model, LlmApiProtocol protocol, ObjectNode body) {
        var credential = resolver.resolveProbeCredential(model);
        if (credential == null) return new Answer(502, "The configured model is not available.", Refusal.UNAVAILABLE);
        if (!protocol.wire().equals(credential.apiProtocol()))
            return new Answer(502, "The configured model protocol changed.", Refusal.UNAVAILABLE);
        try {
            egress.validate(credential.baseUrl());
        } catch (IllegalArgumentException forbidden) {
            return new Answer(502, "The configured provider address is not permitted.", Refusal.UNAVAILABLE);
        }
        var request = body.deepCopy();
        request.put("model", credential.upstreamModelId());
        long output = OutputLimit.clamp(request, MAX_OUTPUT_TOKENS);
        byte[] bytes = mapper.writeValueAsBytes(request);

        var opening = inPlaceOf(model, () -> open(probeId, model, credential, bytes.length, output));
        if (opening.refused() != null) return opening.refused();
        UUID call = Objects.requireNonNull(opening.call());
        @Nullable CallUsage usage = null;
        @Nullable ModelCallFailure failure = null;
        try {
            var answer = Objects.requireNonNull(client.post()
                    .uri(URI.create(credential.baseUrl().strip().replaceAll("/+$", "") + protocol.upstreamPath()))
                    .attribute(ModelEgressConfig.PROBE_CALL, ModelEgressConfig.PROBE_MARK)
                    .headers(headers -> headers.putAll(UpstreamHeaders.of(credential)))
                    .bodyValue(bytes)
                    .exchangeToMono(response -> response.bodyToMono(byte[].class)
                            .defaultIfEmpty(new byte[0])
                            .map(answered -> new Answer(
                                    response.statusCode().value(), new String(answered, StandardCharsets.UTF_8))))
                    .timeout(CALL_TIMEOUT)
                    .block());
            resolver.answered(model, credential, answer.status());
            if (answer.status() >= 200 && answer.status() < 300) usage = measured(answer.body());
            else {
                usage = CallUsage.NONE;
                failure = new ModelCallFailure(ModelCallFailure.UPSTREAM_STATUS, answer.status());
            }
            return answer;
        } catch (RuntimeException failed) {
            // Work that may have reached the provider keeps its charge.
            if (failure == null) {
                usage = neverConnected(failed) ? CallUsage.NONE : usage;
                failure = new ModelCallFailure(failed.getClass().getSimpleName(), null);
            }
            throw failed;
        } finally {
            var measured = usage;
            var ended = failure;
            inPlaceOf(model, () -> recorder.complete(call, model.workspaceId(), measured, ended));
        }
    }

    /** The call belongs to the workspace of the model, or to none when the instance provides it. */
    private <T> T inPlaceOf(LlmModelResolver.ConnectionRef model, Supplier<T> step) {
        Long workspace = model.workspaceId();
        return Objects.requireNonNull(ownTransaction.execute(_ -> {
            var answer = new AtomicReference<@Nullable T>();
            Runnable visit = () -> {
                answer.set(step.get());
                ledger.flush();
            };
            if (workspace == null) places.inNoWorkspace(visit);
            else places.inOwnWorkspaces(List.of(workspace), _ -> visit.run());
            return Objects.requireNonNull(answer.get());
        }));
    }

    /** Lock order: budget, model, pool. The row counts against the pool until the call settles. */
    private Opening open(
            UUID probeId,
            LlmModelResolver.ConnectionRef model,
            LlmModelResolver.ProviderCredential credential,
            int input,
            long output) {
        if (restore.heldForStart()) return refused(503, Refusal.UNAVAILABLE, "Model calls are paused during recovery.");
        Long workspace = model.workspaceId();
        var choice = workspace == null ? recorder.lockInstallationBudget() : null;
        var charge = admission.admitProbe(model);
        if (!charge.model().equals(credential.upstreamModelId()))
            throw new LlmModelUnavailableException("The probe model changed before the call started");
        var price = charge.price();
        var bound = price.upperBound(input, output);
        if (workspace != null
                && budgets.hold(workspace, UsageSourceType.PROBE, price.fundingSource(), price.pricingState(), bound)
                        != LlmBudgetHold.FITS)
            return refused(
                    429, Refusal.BUDGET, "The workspace budget blocked this test. Check AI models → Usage and budget.");
        if (!hasRoom(credential.callPoolId(), workspace, probeId))
            return refused(503, Refusal.CAPACITY, "The model has no free call. Try the test again later.");
        var call = new LlmUsageEvent.OpenCall(
                workspace,
                "MODEL_CAPABILITY_PROBE",
                UsageSourceType.PROBE,
                probeId,
                0,
                null,
                ModelKind.CHAT,
                null,
                charge.model(),
                price,
                bound,
                recorder.recoveryDeadline(CALL_TIMEOUT),
                model.scope() == UsageFundingSource.INSTANCE ? model.modelId() : null);
        UUID id;
        if (choice == null) id = recorder.open(call);
        else {
            id = recorder.openInstallation(call, choice).orElse(null);
            if (id == null)
                return refused(
                        429,
                        Refusal.BUDGET,
                        "The installation budget blocked this test. Check AI models → Usage and budget.");
        }
        var row = ledger.lockCall(id, workspace).orElseThrow();
        row.setRuntimePoolId(credential.callPoolId());
        row.setRuntimeAttempt(mapper.createObjectNode().put("maxInput", input).put("maxOutput", output));
        row.setDispatchedAt(ledger.databaseClock());
        return new Opening(id, null);
    }

    private boolean hasRoom(long pool, @Nullable Long workspace, UUID probeId) {
        var limits = pools.lockAdmission(pool)
                .orElseThrow(() -> new LlmModelUnavailableException("The probe model lost its call pool"));
        var used = ledger.runtimeCapacity(pool, workspace, probeId);
        var perMinute = limits.getRequestsPerMinute();
        return limits.getCooldownMillis() == 0
                && used.getBusy() < LlmCallLimit.effective(limits.getLearnedLimit(), limits.getMaxConcurrentCalls())
                && (perMinute == null || used.getCalls() < perMinute);
    }

    /** @return {@code null} when the answer reports no readable token count, so the call keeps its bound */
    private @Nullable CallUsage measured(String body) {
        try {
            var usage = ProbeTokenUsage.from(mapper.readTree(body));
            return usage == null ? null : usage.toCallUsage();
        } catch (JacksonException | IllegalArgumentException unreadable) {
            return null;
        }
    }

    /** Whether no connection to the upstream was made, so no byte of the request left. */
    private static boolean neverConnected(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException
                    || cause instanceof NoRouteToHostException
                    || cause instanceof UnknownHostException
                    || cause instanceof SSLHandshakeException) {
                return true;
            }
        }
        return false;
    }
}
