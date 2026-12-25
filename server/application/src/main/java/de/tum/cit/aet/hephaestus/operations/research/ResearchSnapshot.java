package de.tum.cit.aet.hephaestus.operations.research;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.ResearchParticipationQuery.ResearchQuestion;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import java.time.Instant;
import java.util.Map;

/**
 * Rows read from one REPEATABLE READ snapshot, with database identifiers. These identifiers never leave
 * the server: {@link ResearchDatasetAssembler} replaces every one of them with a per-export key.
 *
 * @param grants account id → the exact consent decision that authorised it at the snapshot
 * @param rows the rows that the authorised people's results, feedback and reviews need
 */
record ResearchSnapshot(
        long workspaceId, Instant cutoff, ResearchQuestion question, Map<Long, Long> grants, ResearchRows rows) {

    ResearchSnapshot {
        grants = Map.copyOf(grants);
    }
}
