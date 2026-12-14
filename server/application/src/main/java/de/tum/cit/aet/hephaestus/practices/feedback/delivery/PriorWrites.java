package de.tum.cit.aet.hephaestus.practices.feedback.delivery;

import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.UncertaintyResolution;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopyReadback;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** The uncertain write that a send reconciles. A send that settles and a restore check that recovers it both resolve it. */
public final class PriorWrites {
    private PriorWrites() {}

    /**
     * Resolves the uncertain write that a send reconciles ({@code payload.reconciles}) once each of the feedback's
     * started copies is known: found when one was found, absent when each read back absent. While a started copy is
     * still unknown, the write stays unresolved and its lane stays blocked.
     */
    public static void resolve(AgentActions actions, long workspaceId, JsonNode payload, List<FeedbackCopy> children) {
        var prior = payload.path("reconciles");
        if (!prior.isString()) return;
        var started = children.stream()
                .filter(copy -> copy.getWriteStartedAt() != null)
                .toList();
        if (started.isEmpty()
                || started.stream()
                        .anyMatch(copy ->
                                copy.getExternalRef() == null && copy.getReadback() != FeedbackCopyReadback.ABSENT))
            return;
        boolean found = started.stream().anyMatch(copy -> copy.getExternalRef() != null);
        actions.resolveUncertainty(
                workspaceId,
                UUID.fromString(prior.asString()),
                found ? UncertaintyResolution.FOUND : UncertaintyResolution.ABSENT);
    }
}
