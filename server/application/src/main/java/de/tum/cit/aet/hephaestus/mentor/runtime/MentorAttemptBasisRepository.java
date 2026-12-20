package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The basis SQL: each row copies its owner from the attempt. The team boundary columns stay at their defaults: no new
 * team member's history is withheld (policy T1), and their removal drops them.
 */
@WorkspaceAgnostic("The mentor's rows are owner-scoped; row-level security scopes them to the bound owner")
interface MentorAttemptBasisRepository extends Repository<MentorAttemptBasis, UUID> {
    @Modifying
    @Query(value = """
            INSERT INTO mentor_attempt_basis(attempt_id, account_id, owner_kind, team_id, workspace_id, recorded_at)
            SELECT a.id, a.account_id, a.owner_kind, a.team_id, a.workspace_id, clock_timestamp()
            FROM mentor_attempt a
            WHERE a.id = :attempt AND a.owner_kind = :owner
            ON CONFLICT (attempt_id) DO NOTHING
            """, nativeQuery = true)
    int insertBasis(@Param("attempt") UUID attempt, @Param("owner") String owner);

    /** The attempt's basis row, held until the transaction ends, so one writer at a time numbers its edges. */
    @Query(value = """
            SELECT attempt_id FROM mentor_attempt_basis WHERE attempt_id = :attempt AND owner_kind = :owner FOR UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockBasis(@Param("attempt") UUID attempt, @Param("owner") String owner);

    /** Drops the edges that the attempt has, and keeps its basis row. */
    @Modifying
    @Query(
            value = "DELETE FROM mentor_attempt_basis_edge WHERE attempt_id = :attempt AND owner_kind = :owner",
            nativeQuery = true)
    int deleteEdges(@Param("attempt") UUID attempt, @Param("owner") String owner);

    /** The next edge, numbered after the attempt's last one. The caller holds the basis row. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_attempt_basis_edge(attempt_id, ordinal, account_id, owner_kind, team_id, workspace_id,
                kind, ref_id, ref_revision, ref_at, bounded)
            SELECT b.attempt_id,
                COALESCE((SELECT max(e.ordinal) FROM mentor_attempt_basis_edge e
                    WHERE e.attempt_id = b.attempt_id AND e.owner_kind = b.owner_kind), -1) + 1,
                b.account_id, b.owner_kind, b.team_id, b.workspace_id, :#{#edge.kind().name()},
                :#{#edge.refId()}, CAST(:#{#edge.refRevision()} AS varchar),
                CAST(:#{#edge.refAt()} AS timestamptz), false
            FROM mentor_attempt_basis b
            WHERE b.attempt_id = :attempt AND b.owner_kind = :owner
            """, nativeQuery = true)
    int insertEdge(@Param("attempt") UUID attempt, @Param("owner") String owner, @Param("edge") BasisEdge edge);
}
