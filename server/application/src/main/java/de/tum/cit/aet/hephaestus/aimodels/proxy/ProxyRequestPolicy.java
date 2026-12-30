package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.EgressPolicy;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Recheck the live choice before each proxy request; queued snapshots are not permission. */
@Service
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class ProxyRequestPolicy {
    private final ProductFeedbackDraftCalls drafts;
    private final LlmModelResolver resolver;
    private final EgressPolicy egress;
    private final AttemptCallOwners owners;

    void validateTarget(String baseUrl) {
        egress.validate(baseUrl);
    }

    /**
     * Why the call may not be sent now, or null when it may. The attempt's owner decides for its calls. A board that the
     * board review switch stops is {@link ProxyRefusal#BOARD_REVIEWS_OFF}, whatever its members chose. A call whose inputs
     * may no longer be used is {@link ProxyRefusal#INPUTS_OUTDATED} while another attempt can capture them again, and
     * {@link ProxyRefusal#INPUTS_GONE} after that. Every other refusal is {@link ProxyRefusal#AI_CHOICE}. A read that
     * fails throws: it is no refusal, and the call is not sent.
     */
    @Transactional(readOnly = true)
    public @Nullable ProxyRefusal refusal(ProxyRouting request) {
        // The dispatch grant decides a person's own call: their AI choice, the operator's model and both caps.
        if (request.attempt().personal() != null) return null;
        var attempt = request.ownedAttempt();
        if (attempt == null) return allows(request) ? null : ProxyRefusal.AI_CHOICE;
        return switch (owners.scope(attempt.source()).refusal(attempt, request.target())) {
            case null -> null;
            case AI_CHOICE -> ProxyRefusal.AI_CHOICE;
            case BOARD_REVIEWS_OFF -> ProxyRefusal.BOARD_REVIEWS_OFF;
            case INPUTS_OUTDATED -> ProxyRefusal.INPUTS_OUTDATED;
            case INPUTS_GONE -> ProxyRefusal.INPUTS_GONE;
        };
    }

    /**
     * Tells the attempt's owner that the board review switch refused its call. Call it outside a transaction: what the owner
     * ends commits on its own.
     */
    public void sharedWorkRefused(ProxyRouting request) {
        var attempt = request.ownedAttempt();
        if (attempt != null) owners.scope(attempt.source()).sharedWorkRefused(attempt);
    }

    /** As {@link #sharedWorkRefused}, for a call refused with {@link ProxyRefusal#INPUTS_OUTDATED}. */
    public void inputsOutdated(ProxyRouting request) {
        var attempt = request.ownedAttempt();
        if (attempt != null) owners.scope(attempt.source()).inputsOutdated(attempt);
    }

    /** Whether a call that AI Models answers for itself may be sent. */
    private boolean allows(ProxyRouting request) {
        Long workspaceId = request.workspaceId();
        var attempt = request.attempt();
        if (attempt.sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT)
            return workspaceId == null
                    && request.connectionScope() == UsageFundingSource.INSTANCE
                    && drafts.waiting(attempt.sourceId(), attempt.number())
                            .filter(call -> Objects.equals(request.modelId(), call.llmModelId()))
                            .isPresent();
        if (attempt.sourceType() == UsageSourceType.PROBE)
            return attempt.runId() == null
                    && attempt.number() == 0
                    && resolver.resolveProbeCredential(new LlmModelResolver.ConnectionRef(
                                    request.connectionScope(), request.connectionId(), request.modelId(), workspaceId))
                            != null;
        // No call bills a past source.
        return false;
    }
}
