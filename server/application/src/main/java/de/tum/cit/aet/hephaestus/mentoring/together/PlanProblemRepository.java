package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface PlanProblemRepository extends Repository<PlanProblem, PlanProblem.Id> {
    PlanProblem save(PlanProblem problem);

    @Query("""
            SELECT p FROM PlanProblem p WHERE p.workspaceId = :workspaceId AND p.id.itemId = :itemId
            ORDER BY p.id.problemId
            """)
    List<PlanProblem> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** As {@link #of} for a reader without the lock. It keeps no entity that a later step in the transaction would find. */
    @Query("""
            SELECT p.id.problemId AS id, p.state AS state, p.version AS version, p.revision AS revision,
                p.personal AS personal, p.serious AS serious, p.places AS places, p.names AS names
            FROM PlanProblem p WHERE p.workspaceId = :workspaceId AND p.id.itemId = :itemId
            ORDER BY p.id.problemId
            """)
    List<Values> read(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    interface Values {
        UUID getId();

        Problem.State getState();

        int getVersion();

        String getRevision();

        boolean isPersonal();

        boolean isSerious();

        String[] getPlaces();

        String[] getNames();
    }
}
