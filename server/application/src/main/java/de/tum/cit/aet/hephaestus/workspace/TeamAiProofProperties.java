package de.tum.cit.aet.hephaestus.workspace;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * AI review of team work. No team AI rule is decided (ADR 0165), so the list below is the only permission, and it is for
 * a proof on synthetic data only.
 *
 * @param proofWorkspaceIds the workspaces whose team work may reach an AI model. Empty by default, which permits none.
 *     Team work names no developer, so no member choice narrows a listed workspace: all of its submitted content is
 *     permitted. List only workspaces that hold synthetic data. The server logs a warning at startup while the list is
 *     not empty.
 */
@ConfigurationProperties(prefix = "hephaestus.practice-review.team-ai")
public record TeamAiProofProperties(@DefaultValue Set<Long> proofWorkspaceIds) {
    public TeamAiProofProperties {
        proofWorkspaceIds = Set.copyOf(proofWorkspaceIds);
    }
}
