package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.workspace.spi.TeamAiPermission;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Permits the team work of the listed proof workspaces and of no other. */
@Service
class ProofTeamAiPermission implements TeamAiPermission {
    private static final Logger log = LoggerFactory.getLogger(ProofTeamAiPermission.class);

    private final Set<Long> permitted;

    ProofTeamAiPermission(TeamAiProofProperties properties) {
        permitted = properties.proofWorkspaceIds();
        if (!permitted.isEmpty()) {
            log.warn(
                    "hephaestus.practice-review.team-ai.proof-workspace-ids is set: all team work of workspaces {} may"
                            + " reach AI models. Use it only for synthetic data, never for real people's work.",
                    new TreeSet<>(permitted));
        }
    }

    @Override
    public boolean permitsTeamWork(long workspaceId) {
        return permitted.contains(workspaceId);
    }
}
