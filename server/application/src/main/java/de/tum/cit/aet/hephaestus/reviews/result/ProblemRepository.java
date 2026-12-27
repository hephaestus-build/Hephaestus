package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

@RawObservationAccess
@NamedInterface(name = "result", propagate = false)
public interface ProblemRepository extends JpaRepository<Problem, UUID> {
    Optional<Problem> findByIdAndWorkspaceId(UUID id, long workspaceId);

    List<Problem> findByWorkspaceIdAndResultIdOrderByPositionAsc(long workspaceId, UUID resultId);

    List<Problem> findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
            long workspaceId, Collection<UUID> resultIds);

    /** The citations of each problem of the results, without the rest of the problem. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository$Citations(p.resultId, p.citations)
        FROM Problem p WHERE p.workspaceId = :workspaceId AND p.resultId IN :resultIds
        ORDER BY p.resultId, p.position
        """)
    List<Citations> findCitations(
            @Param("workspaceId") long workspaceId, @Param("resultIds") Collection<UUID> resultIds);

    record Citations(UUID resultId, JsonNode citations) {}

    List<Problem> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    /** The identity of each of the problems that has one. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository$Identity(p.id, p.identity)
        FROM Problem p WHERE p.workspaceId = :workspaceId AND p.id IN :ids AND p.identity IS NOT NULL
        """)
    List<Identity> findIdentities(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    record Identity(UUID id, String identity) {}

    /**
     * The problems with {@code identity} of the other results of the same practice, item, developer and team as
     * {@code resultId}, of a version that expects the same ({@code alikeVersionIds}, from {@code MeaningKeys}). A row
     * that says No longer present speaks for each of them.
     */
    @Query(value = """
        SELECT p.id FROM result n
        JOIN review nv ON nv.id = n.review_id AND nv.workspace_id = n.workspace_id
        JOIN result r ON r.workspace_id = n.workspace_id AND r.practice_id = n.practice_id AND r.item_id = n.item_id
          AND r.id <> n.id AND r.person_account_id IS NOT DISTINCT FROM n.person_account_id
          AND r.practice_version_id IN (:alikeVersionIds)
        JOIN review rv ON rv.id = r.review_id AND rv.workspace_id = r.workspace_id
          AND rv.audience_team_id IS NOT DISTINCT FROM nv.audience_team_id
        JOIN problem p ON p.workspace_id = r.workspace_id AND p.result_id = r.id AND p.identity = :identity
        WHERE n.workspace_id = :workspaceId AND n.id = :resultId
        """, nativeQuery = true)
    List<UUID> findIdsOfSameIdentity(
            @Param("workspaceId") long workspaceId,
            @Param("resultId") UUID resultId,
            @Param("alikeVersionIds") Collection<Long> alikeVersionIds,
            @Param("identity") String identity);

    /**
     * Records the identity of a problem sealed before problems recorded their identity, once a comparison computed it.
     * A problem that has an identity keeps it. The update does not clear the persistence context: the seal still changes
     * the review item and practice it holds, and a loaded problem is immutable and its identity unread there.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
        UPDATE problem SET identity = :identity
        WHERE workspace_id = :workspaceId AND id = :id AND identity IS NULL
        """, nativeQuery = true)
    int recordIdentity(
            @Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("identity") String identity);
}
