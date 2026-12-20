package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallOwner;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ConversationSandboxRevocations;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;

/** The Mentor's real answers to the model proxy for a conversation turn, over a proxy test's own mocks. */
public final class TurnCallFixtures {
    private TurnCallFixtures() {}

    public static CallOwner calls(
            ConversationTurnAccess turns,
            ConversationScopeFence scopes,
            ConversationSandboxRevocations revocations,
            AgentRuns runs,
            RunModelRoutes routes) {
        return new TurnAttemptCalls(turns, scopes, revocations, runs, routes);
    }
}
