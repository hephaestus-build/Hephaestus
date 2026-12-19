package de.tum.cit.aet.hephaestus.workspaces.spi;

/**
 * Whether a workspace permits an AI model to read its team work. Team work names no developer, so no member choice
 * covers it. ADR 0165's course rule permits it in a workspace that has the team mentor on. The answer is current: an
 * implementation keeps no cache. A read that fails throws.
 *
 * <p>Ask about a review through the review's own check, which decides whether it is team work.
 */
public interface TeamAiPermission {
    /** Why a review of team work is refused or stopped when the rule permits no model: one text for every refusal. */
    String NOT_PERMITTED = "The review is team work, and no team AI rule lets a model read it.";

    boolean permitsTeamWork(long workspaceId);
}
