package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface PlanProblemRepository extends Repository<PlanProblem, PlanProblem.Id> {
    @Transactional
    PlanProblem save(PlanProblem problem);

    @Query("""
            SELECT p FROM PlanProblem p WHERE p.workspaceId = :workspaceId AND p.id.itemId = :itemId
            ORDER BY p.id.problemId
            """)
    List<PlanProblem> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** Clears what the row copied out of statements. The rest of the row stays. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE feedback_plan_problem SET places = '{}', names = '{}'
            WHERE workspace_id = :workspaceId AND item_id = ANY(CAST(:itemIds AS bigint[]))
              AND problem_id = ANY(CAST(:problemIds AS uuid[])) AND (places <> '{}' OR names <> '{}')
            """)
    int forgetWords(
            @Param("workspaceId") long workspaceId,
            @Param("itemIds") Long[] itemIds,
            @Param("problemIds") UUID[] problemIds);

    /** As {@link #of} for a reader without the lock. It keeps no entity that a later step in the transaction would find. */
    default List<Problem> read(long workspaceId, long itemId) {
        return values(workspaceId, itemId).stream()
                .map(row -> new Problem(
                        row.getId(),
                        row.getState(),
                        row.getVersion(),
                        row.getRevision(),
                        row.isPersonal(),
                        row.isSerious(),
                        Stream.of(row.getPlaces()).map(Where::parse).toList(),
                        List.of(row.getNames())))
                .toList();
    }

    @Query("""
            SELECT p.id.problemId AS id, p.state AS state, p.version AS version, p.revision AS revision,
                p.personal AS personal, p.serious AS serious, p.places AS places, p.names AS names
            FROM PlanProblem p WHERE p.workspaceId = :workspaceId AND p.id.itemId = :itemId
            ORDER BY p.id.problemId
            """)
    List<Values> values(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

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
