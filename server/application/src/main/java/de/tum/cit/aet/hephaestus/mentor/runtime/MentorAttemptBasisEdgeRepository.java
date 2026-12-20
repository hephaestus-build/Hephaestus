package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The reads of what a personal attempt recorded that it read. */
@WorkspaceAgnostic("The mentor's rows are account-owned; row-level security scopes them to the bound account")
public interface MentorAttemptBasisEdgeRepository
        extends Repository<MentorAttemptBasisEdge, MentorAttemptBasisEdge.Key> {

    /** The edges of the account's personal attempts among {@code attempts}, by attempt and then in recorded order. */
    @Query(value = """
            SELECT attempt_id AS attempt, kind, ref_id AS refId
            FROM mentor_attempt_basis_edge
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND attempt_id IN (:attempts)
            ORDER BY attempt_id, ordinal
            """, nativeQuery = true)
    List<Edge> personalEdges(@Param("account") long account, @Param("attempts") Collection<UUID> attempts);

    interface Edge {
        UUID getAttempt();

        String getKind();

        String getRefId();
    }
}
