package de.tum.cit.aet.hephaestus.agent.proxy;

import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.agent.config.ModelAssignmentLimits;
import de.tum.cit.aet.hephaestus.agent.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.agent.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalCallOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelCalls;
import de.tum.cit.aet.hephaestus.practices.spi.ModelKind;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Sends a personal attempt's model call through the model proxy, in this process: the same egress, pool, output limit
 * and ledger as every other call. The proxy checks the lease, the grant and the dispatch grant before the call leaves
 * ({@link ProxyRoutingService#ownsAttempt}, {@link ProxyRoutingService#dispatchRefusal}, {@link ProxyCallLedger}).
 */
@Component
@ConditionalOnAgentRuntime
class PersonalModelCallsAdapter implements PersonalModelCalls {

    private final LlmProxyService proxy;
    private final LlmModelResolver models;
    private final PersonalCallCheck check;
    private final ProxyAccounting accounting;
    private final ObjectMapper mapper;

    PersonalModelCallsAdapter(
            LlmProxyService proxy,
            LlmModelResolver models,
            PersonalCallCheck check,
            ProxyAccounting accounting,
            ObjectMapper mapper) {
        this.proxy = proxy;
        this.models = models;
        this.check = check;
        this.accounting = accounting;
        this.mapper = mapper;
    }

    @Override
    public PersonalCallOutcome send(PersonalAttemptCredential credential, byte[] body) {
        // In process, a stream has no reader, and the usage request that the proxy adds to one could be sent twice.
        if (proxy.requestsStream(body)) throw new IllegalArgumentException("A personal call must not ask for a stream");
        if (!check.available()) {
            accounting.refused(ProxyRefusal.PERSONAL_UNAVAILABLE);
            return refused(PersonalCallOutcome.Cause.UNAVAILABLE);
        }
        // The ledger keeps the epoch as an int, as the dispatch grant does.
        if (credential.leaseEpoch() < 0 || credential.leaseEpoch() > Integer.MAX_VALUE) {
            accounting.refused(ProxyRefusal.PERSONAL_EPOCH_OUT_OF_RANGE);
            return refused(PersonalCallOutcome.Cause.STALE_ATTEMPT);
        }
        var route = credential.route();
        var model = models.resolveInstanceModel(route.modelId());
        if (model == null
                || !Objects.equals(model.ref().connectionId(), route.connectionId())
                || !model.protocol().serves(ModelKind.CHAT)) {
            accounting.refused(ProxyRefusal.PERSONAL_MODEL_GONE);
            return refused(PersonalCallOutcome.Cause.NOT_GRANTED);
        }
        var routing = new ProxyRouting(
                "personal:" + credential.attemptId(),
                model.protocol().wire(),
                "",
                UsageFundingSource.INSTANCE,
                route.connectionId(),
                route.modelId(),
                null,
                new ProxyRouting.BilledAttempt(
                        UsageSourceType.PERSONAL_CONVERSATION,
                        credential.attemptId(),
                        (int) credential.leaseEpoch(),
                        null,
                        null,
                        null,
                        credential),
                Instant.now().plus(ModelAssignmentLimits.CONVERSATION_CALL_CEILING),
                (long) route.maxOutputTokens());
        var response =
                Objects.requireNonNull(proxy.serve(routing, model.protocol(), null, new HttpHeaders(), body, null));
        if (response.getStatusCode().is2xxSuccessful()) return new PersonalCallOutcome.Answered(bytes(response));
        String rule = response.getHeaders().getFirst(LlmProxyService.REFUSAL_HEADER);
        return refused(cause(rule == null ? null : ProxyRefusal.valueOf(rule)));
    }

    private static PersonalCallOutcome.Cause cause(@Nullable ProxyRefusal rule) {
        return switch (rule) {
            case ATTEMPT_ENDED -> PersonalCallOutcome.Cause.STALE_ATTEMPT;
            case PERSONAL_GRANT_ENDED -> PersonalCallOutcome.Cause.GRANT_ENDED;
            case PERSONAL_GRANT_BUSY -> PersonalCallOutcome.Cause.GRANT_BUSY;
            case PERSONAL_NOT_GRANTED -> PersonalCallOutcome.Cause.NOT_GRANTED;
            case CAPACITY, CALLS_IN_FLIGHT -> PersonalCallOutcome.Cause.NO_CAPACITY;
            case null, default -> PersonalCallOutcome.Cause.FAILED;
        };
    }

    private byte[] bytes(ResponseEntity<?> response) {
        Object result = response.getBody();
        if (result instanceof byte[] raw) return raw;
        if (result instanceof String text) return text.getBytes(StandardCharsets.UTF_8);
        return result == null ? new byte[0] : mapper.writeValueAsBytes(result);
    }

    private static PersonalCallOutcome refused(PersonalCallOutcome.Cause cause) {
        return new PersonalCallOutcome.Refused(cause);
    }
}
