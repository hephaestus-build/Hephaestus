package de.tum.cit.aet.hephaestus.practices.feedback.delivery;

import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.UncertaintyResolution;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopyReadback;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;

/** The uncertain write that a send reconciles. A send that settles and a restore check that recovers it both resolve it. */
public final class PriorWrites {
    private PriorWrites() {}

    /**
     * Resolves the uncertain write that a send reconciles ({@code payload.reconciles}) once each of the feedback's
     * started copies is known: found when one was found, absent when each read back absent. While a started copy is
     * still unknown, the write stays unresolved and its lane stays blocked. Returns false while a remaining copy
     * needs proof. If erasure removed the started copies, the send can end and the prior resolution stays unset.
     */
    public static boolean resolve(
            AgentActions actions,
            long workspaceId,
            JsonNode payload,
            List<FeedbackCopy> children,
            Predicate<FeedbackCopy> provesReceipt) {
        var prior = payload.path("reconciles");
        if (!prior.isString()) return true;
        var started = children.stream()
                .filter(copy -> copy.getWriteStartedAt() != null)
                .toList();
        if (started.isEmpty()) return true;
        if (started.stream()
                .anyMatch(copy -> copy.getExternalRef() == null
                        ? copy.getReadback() != FeedbackCopyReadback.ABSENT
                        : !provesReceipt.test(copy))) return false;
        boolean found = started.stream().anyMatch(copy -> copy.getExternalRef() != null);
        actions.resolveUncertainty(
                workspaceId,
                UUID.fromString(prior.asString()),
                found ? UncertaintyResolution.FOUND : UncertaintyResolution.ABSENT);
        return true;
    }
}
