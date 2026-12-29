package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.ProblemLineage;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProblemLineageRepository extends JpaRepository<ProblemLineage, UUID> {
    /** The lineage that a result recorded against its previous comparable result. */
    List<ProblemLineage> findByWorkspaceIdAndResultId(long workspaceId, UUID resultId);

    /** Where one problem stands now, as {@link ProblemStandings#findStanding} reads it. */
    interface ProblemStanding {
        UUID getProblemId();

        /** The comparison of the newest lineage row whose problem has the cited problem's identity. */
        String getComparison();

        /** The result that wrote that row. */
        UUID getResultId();

        /**
         * Whether the chain from the cited problem to now is broken, so that no row proves anything about now. It
         * breaks at a result of the same practice, item and developer that is newer than the cited problem's own result
         * when that newer result has a version of another meaning key, ended as it was written, or was measured with
         * another model method and no row compares it with the cited problem's result or a newer usable one.
         */
        boolean getUnchained();
    }
}
