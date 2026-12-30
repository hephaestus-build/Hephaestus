package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.call.GatewayAttempts;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import java.io.Serial;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnAgentRuntime
class ProxyRoutingService {
    private final AttemptCallOwners owners;
    private final ObjectMapper objectMapper;
    private final AgentRuns runs;
    private final ProductFeedbackDraftCalls drafts;
    private final LlmModelResolver models;
    private final AgentRunAuthority authority;
    private final PersonalCallChecks personal;

    ProxyRoutingService(
            AttemptCallOwners owners,
            ObjectMapper mapper,
            AgentRuns runs,
            ProductFeedbackDraftCalls drafts,
            LlmModelResolver models,
            AgentRunAuthority authority,
            PersonalCallChecks personal) {
        this.owners = owners;
        this.objectMapper = mapper;
        this.runs = runs;
        this.drafts = drafts;
        this.models = models;
        this.authority = authority;
        this.personal = personal;
    }

    /**
     * The band of the call, for its pool. The attempt's owner names it; a report draft and a capability probe are
     * background work, and a person waits for the answer to their own question.
     *
     * @throws ResponseStatusException 409 when the attempt's work no longer exists
     */
    AgentRunBand band(ProxyRouting routing) {
        if (routing.attempt().sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT
                || routing.attempt().sourceType() == UsageSourceType.PROBE) return AgentRunBand.BACKGROUND;
        if (routing.attempt().personal() != null) return AgentRunBand.INTERACTIVE;
        var attempt = routing.ownedAttempt();
        if (attempt == null) throw attemptEnded();
        return owners.scope(attempt.source()).band(attempt).orElseThrow(ProxyRoutingService::attemptEnded);
    }

    boolean ownsAttempt(ProxyRouting routing) {
        var billed = routing.attempt();
        if (billed.sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT)
            return billed.runId() != null
                    && runs.isCurrent(new AgentRunRef(billed.runId(), AgentRunRef.INSTANCE_SCOPE), billed.epoch())
                    && drafts.waits(billed.sourceId(), billed.number());
        if (billed.sourceType() == UsageSourceType.PROBE)
            return routing.workDeadline() != null && Instant.now().isBefore(routing.workDeadline());
        // Also while the call waits for its pool, so a Stop frees the wait.
        var credential = billed.personal();
        if (credential != null) return personal.leaseHeld(credential);
        var attempt = routing.ownedAttempt();
        return attempt != null && owners.scope(attempt.source()).holds(attempt);
    }

    /**
     * The authorization recheck at model dispatch (ADR 0134): the proxy's refusal when the run's authority narrowed
     * since the work was requested, and the run ended, or when the claim no longer holds the run. {@code null} while
     * both hold. A capability probe serves no one's request, and a report draft is instance work that carries no
     * workspace authority. A call without a run or workspace never owns its attempt, so {@link #ownsAttempt} has
     * refused it.
     */
    @Nullable
    ProxyRefusal dispatchRefusal(ProxyRouting routing) {
        var attempt = routing.attempt();
        if (attempt.sourceType() == UsageSourceType.PROBE
                || attempt.sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT) return null;
        UUID run = attempt.runId();
        Long workspace = routing.workspaceId();
        if (run == null || workspace == null) return null;
        try {
            authority.require(new AgentRunFence(run, workspace, attempt.epoch()), AuthorityBoundary.MODEL_DISPATCH);
            return null;
        } catch (AuthorityRefusedException narrowed) {
            return ProxyRefusal.AUTHORITY_CHANGED;
        } catch (StaleRunException ended) {
            return ProxyRefusal.ATTEMPT_ENDED;
        }
    }

    /**
     * Sends a request only inside the fence of the attempt's owner, which holds what the owner checked until the request
     * has left; {@code null} for a call whose send needs no fence.
     */
    @Nullable
    Consumer<Runnable> sendFence(ProxyRouting routing) {
        var attempt = routing.ownedAttempt();
        if (attempt == null) return null;
        var fence = owners.fence(attempt.source());
        return handoff -> {
            switch (fence.send(attempt, routing.target(), handoff)) {
                case SENT -> {}
                case BUSY -> throw new ModelRequestRefused(true);
                case ENDED -> throw new ModelRequestRefused(false);
            }
        };
    }

    /**
     * Whether the fence of the attempt's owner decides by itself if the call may go. The proxy then asks no rule after its
     * waits, and it asks for the reason only when the fence refused.
     */
    boolean decidesAtSend(ProxyRouting routing) {
        var attempt = routing.ownedAttempt();
        return attempt != null && owners.decidesAtSend(attempt.source());
    }

    /**
     * The model request may not go to its provider. A busy refusal leaves the attempt running, and its call may ask
     * again; otherwise the attempt has ended.
     */
    static final class ModelRequestRefused extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final boolean busy;

        ModelRequestRefused(boolean busy) {
            this.busy = busy;
        }

        ModelRequestRefused(boolean busy, Throwable cause) {
            super(cause);
            this.busy = busy;
        }

        boolean busy() {
            return busy;
        }
    }

    ProxyRouting resolve(ProxyIdentity identity) {
        var draft = identity.draft();
        if (draft != null) return draftRouting(draft);
        var turn = identity.turn();
        if (turn != null) return turnRouting(turn);
        var job = identity.job();
        if (job == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Model credential required");
        return reviewRouting(job);
    }

    private ProxyRouting draftRouting(ProxyAttempt caller) {
        int generation = Objects.requireNonNull(caller.draftGeneration());
        var draft = drafts.waiting(caller.id(), generation).orElseThrow(ProxyRoutingService::attemptEnded);
        var model = models.resolveInstanceModel(draft.llmModelId());
        if (model == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The report model is unavailable");
        var ref = model.ref();
        return new ProxyRouting(
                "report-draft:" + caller.runId(),
                model.protocol().wire(),
                model.credential().baseUrl(),
                ref.scope(),
                ref.connectionId(),
                ref.modelId(),
                null,
                new ProxyRouting.BilledAttempt(
                        UsageSourceType.PRODUCT_FEEDBACK_DRAFT,
                        caller.id(),
                        generation,
                        caller.runId(),
                        null,
                        caller.epoch()),
                caller.workDeadline(),
                ProxyRouting.draftOutputLimit(model, draft.maxOutputTokens()));
    }

    /** The refusal that the authentication filter also gives an attempt that no longer runs, so its runner stops. */
    static ResponseStatusException attemptEnded() {
        return new ResponseStatusException(HttpStatus.CONFLICT, ProxyAttempt.ATTEMPT_ENDED);
    }

    /**
     * The routing of a conversation turn attempt while this worker holds its lease: the route frozen at admission. An
     * attempt that ended or moved on gets {@code 409}, so its host stops.
     */
    private ProxyRouting turnRouting(ProxyAttempt caller) {
        if (!(owners.gateway(CallSource.TURN).claim(caller) instanceof GatewayAttempts.Held held))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This turn attempt no longer holds its lease");
        var admitted = ConversationTurnAdmission.read(held.admission(), LlmPriceJson::isPrice)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "This turn attempt has no model"));
        var route = admitted.route();
        var turn = held.attempt();
        return new ProxyRouting(
                "conversation-turn:" + turn.id(),
                route.apiProtocol(),
                route.baseUrl(),
                route.connectionScope(),
                route.connectionId(),
                route.modelId(),
                turn.workspaceId(),
                new ProxyRouting.BilledAttempt(
                        UsageSourceType.CONVERSATION_TURN, turn.id(), turn.number(), turn.runId()),
                null,
                ProxyRouting.outputLimitOf(admitted.contextWindow(), admitted.maxOutputTokens()));
    }

    /** The claim decides whether this attempt may call at all; its work deadline decides until when. */
    private ProxyRouting reviewRouting(ProxyAttempt caller) {
        return switch (owners.gateway(CallSource.REVIEW).claim(caller)) {
            case GatewayAttempts.Missing _ ->
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Review attempt unavailable");
            case GatewayAttempts.Ended _ -> throw attemptEnded();
            case GatewayAttempts.Held(CallAttempt job, var admission) -> {
                var snapshot = ConfigSnapshot.fromJson(
                        Objects.requireNonNull(admission, "a review attempt froze its model"), objectMapper);
                FrozenModel model = snapshot.model();
                yield new ProxyRouting(
                        "job:" + job.id(),
                        model.apiProtocol().wire(),
                        model.baseUrl(),
                        model.connectionScope(),
                        model.connectionId(),
                        model.modelId(),
                        job.workspaceId(),
                        new ProxyRouting.BilledAttempt(
                                UsageSourceType.REVIEW_JOB, job.id(), job.number(), job.runId(), job.workspaceId()),
                        Objects.requireNonNull(caller.workDeadline(), "a review attempt has a work deadline"),
                        ProxyRouting.outputLimitOf(snapshot.contextWindow(), snapshot.maxOutputTokens()));
            }
        };
    }
}
