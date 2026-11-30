package de.tum.cit.aet.hephaestus.workspace.spi;

/**
 * Whether a workspace permits an AI model to read its team work. Team work names no developer, so no member choice
 * covers it. ADR 0165's course rule permits it in a workspace that has the team mentor on. The answer is current: an
 * implementation keeps no cache. A read that fails throws.
 *
 * <p>Ask about a review through the review's own check, which decides whether it is team work.
 */
public interface TeamAiPermission {
    boolean permitsTeamWork(long workspaceId);
}
