package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.workflows.run.AgentRuns;
import de.tum.cit.aet.hephaestus.workflows.run.call.CallOwner;
import de.tum.cit.aet.hephaestus.workflows.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.workflows.sandbox.claim.ConversationSandboxRevocations;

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
