package de.tum.cit.aet.hephaestus.workspace.spi;

/**
 * Whether a workspace permits an AI model to read its team work. Team work names no developer, so no member choice
 * covers it. ADR 0165 leaves the rule open; the rule that it decides replaces the implementation of this port.
 *
 * <p>Ask about a review through the review's own check, which decides whether it is team work.
 */
public interface TeamAiPermission {
    boolean permitsTeamWork(long workspaceId);
}
