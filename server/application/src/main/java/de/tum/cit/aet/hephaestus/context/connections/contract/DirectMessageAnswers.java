package de.tum.cit.aet.hephaestus.context.connections.contract;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AiRefusalReason;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Whether Hephaestus answers the direct messages of a tool, and what it says to a person whom it does not answer. */
public interface DirectMessageAnswers {
    /** @param text the sentence for the person, the same as in the app */
    record Refusal(AiRefusalReason reason, String text) {}

    /** The switch that keeps every message over the connection without an answer, or empty when all are on. */
    Optional<Unanswered> off(long workspaceId, long connectionId);

    /** The refusal for everybody in a workspace that has no runtime or no ready model, or empty when it has both. */
    Optional<Refusal> unavailable(long workspaceId);

    /**
     * Why this person gets no answer, or empty when they do.
     *
     * @param connectionId the connection whose switch also counts, or null when the caller asked {@link #off} before
     */
    Optional<Refusal> refusal(long workspaceId, long accountId, @Nullable Long connectionId);
}
