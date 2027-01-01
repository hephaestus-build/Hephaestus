package de.tum.cit.aet.hephaestus.context.commands.action;

import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions.IssueAction;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * The removals of the issues of erased reports, and the steps that they leave for an instance admin. A removal is the
 * {@link Wanted#GONE} revision of the action that owns the issue ({@link IssueActions}).
 */
public interface IssueRemovals {
    /**
     * Turns a locked action into the removal of its issue. The removal names no account and carries nothing of the
     * report. It starts after a write that may still run has ended, and an attempt that still runs can no longer write
     * or end the action.
     *
     * @param place kept only when the action has none
     */
    void remove(IssueAction action, String lane, JsonNode payload, String place, Duration within);

    /**
     * Adds the removal of an issue of which only the marker is known. A complete search that finds nothing ends it, with
     * or without a step for an instance admin. A key that has an action keeps it.
     */
    void addRemoval(String key, String lane, JsonNode payload, String place, Duration within);

    /** The places of the removals that still run. */
    List<String> placesOfRunningRemovals();

    /** The removals that ended with a step for an instance admin, newest first. */
    List<IssueAction> steps(int limit);

    /** Those of these removals that still wait for an instance admin. */
    List<IssueAction> stepsAmong(Collection<UUID> ids);

    long countSteps();

    /** Marks the steps that no email named yet, and returns them. */
    List<UUID> announce(int limit);

    /** Deletes a removal whose step an instance admin finished. Empty when there is no such step. */
    Optional<IssueAction> finishStep(UUID id);
}
