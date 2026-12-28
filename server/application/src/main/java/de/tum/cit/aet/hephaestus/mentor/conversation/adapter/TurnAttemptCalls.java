package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.call.GatewayAttempts;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ConversationSandboxRevocations;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.runtime.Refusal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.Serial;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** The model calls of a conversation turn's attempt, which its run's live lease holds. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TurnAttemptCalls implements GatewayAttempts, AttemptCallScope, AttemptCallBilling, AttemptCallFence {
    private final ConversationTurnAccess turns;
    private final ConversationScopeFence scopes;
    private final ConversationSandboxRevocations revocations;
    private final AgentRuns runs;
    private final RunModelRoutes routes;

    @Override
    public CallSource source() {
        return CallSource.TURN;
    }

    @Override
    public Claim claim(ProxyAttempt caller) {
        return turns.find(caller.workspaceId(), caller.id())
                .filter(found -> turns.hasLiveLease(caller.workspaceId(), caller.id(), caller.epoch(), caller.runId()))
                .<Claim>map(turn -> new Held(
                        new CallAttempt(
                                CallSource.TURN, turn.id(), turn.attempt(), caller.runId(), caller.workspaceId()),
                        turn.admission()))
                .orElseGet(Ended::new);
    }

    @Override
    public Optional<AgentRunBand> band(CallAttempt attempt) {
        UUID run = attempt.runId();
        if (run == null) return Optional.empty();
        return runs.facts(new AgentRunRef(run, attempt.workspaceId())).map(AgentRunFacts::band);
    }

    @Override
    public boolean holds(CallAttempt attempt) {
        UUID run = attempt.runId();
        return run != null && turns.hasLiveLease(attempt.workspaceId(), attempt.id(), attempt.number(), run);
    }

    /** The account is the turn's own, never one that the caller names. */
    @Override
    public @Nullable Refusal refusal(CallAttempt attempt, ModelTarget model) {
        return turns.findAccountId(attempt.workspaceId(), attempt.id())
                        .filter(account -> routes.allows(attempt.workspaceId(), account, model))
                        .isPresent()
                ? null
                : Refusal.AI_CHOICE;
    }

    /** A turn always bills: a call that its provider served costs, also when the turn's admission cannot be read. */
    @Override
    public Optional<Bill> bill(CallAttempt attempt, @Nullable Long practiceId) {
        @Nullable
        JsonNode admission = turns.find(attempt.workspaceId(), attempt.id())
                .map(ConversationTurnAccess.TurnState::admission)
                .orElse(null);
        return Optional.of(new Bill(null, admission, null));
    }

    @Override
    public void opened(CallAttempt attempt) {
        turns.modelCallAdmitted(attempt.workspaceId(), attempt.id());
    }

    @Override
    public Sent send(CallAttempt attempt, ModelTarget model, Runnable send) {
        UUID run = attempt.runId();
        if (run == null) return Sent.ENDED;
        long workspace = attempt.workspaceId();
        var scope = turns.runningScope(workspace, attempt.id(), attempt.number(), run)
                .orElse(null);
        if (scope == null) return Sent.ENDED;
        BooleanSupplier current = () -> switch (revocations.admitModelCall(workspace, run)) {
            case BUSY -> throw new RevocationBusy();
            case ENDED -> false;
            case ADMITTED -> holds(attempt);
        };
        try {
            return scopes.admit(scope, current, send) ? Sent.SENT : Sent.ENDED;
        } catch (RevocationBusy | PessimisticLockingFailureException busy) {
            // A sandbox's revocation, or a history removal that held the scope past the lock bound: the attempt still
            // holds its lease.
            return Sent.BUSY;
        }
    }

    /** Leaves the fence's transaction without a send. */
    private static final class RevocationBusy extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }
}
