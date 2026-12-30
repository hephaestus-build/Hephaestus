package de.tum.cit.aet.hephaestus.reviews.problem;

import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.modulith.NamedInterface;

@RawObservationAccess
@NamedInterface(name = "problem", propagate = false)
public interface ProblemRepository extends JpaRepository<Problem, UUID> {
    Optional<Problem> findByIdAndWorkspaceId(UUID id, long workspaceId);

    List<Problem> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    /** The problems of one item, practice and subject. The caller holds the item's lock when it adds one. */
    @Query(value = """
        SELECT p.* FROM problem p
        WHERE p.workspace_id = :workspaceId AND p.item_id = :itemId AND p.practice_id = :practiceId
          AND p.about_account_id IS NOT DISTINCT FROM :aboutAccountId
          AND p.about_role IS NOT DISTINCT FROM CAST(:aboutRole AS varchar)
        ORDER BY p.id
        """, nativeQuery = true)
    List<Problem> findOfSubject(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("practiceId") long practiceId,
            @Param("aboutAccountId") @Nullable Long aboutAccountId,
            @Param("aboutRole") @Nullable String aboutRole);

    /** The problems that these results sighted, seen or not. */
    @Query(value = """
        SELECT DISTINCT p.* FROM problem p JOIN sighting s ON s.problem_id = p.id AND s.workspace_id = p.workspace_id
        WHERE p.workspace_id = :workspaceId AND s.result_id IN (:resultIds)
        """, nativeQuery = true)
    List<Problem> findSightedBy(@Param("workspaceId") long workspaceId, @Param("resultIds") Collection<UUID> resultIds);

    /** The ids of the problems that these results sighted, seen or not: read before the results are deleted. */
    @Query(value = """
        SELECT DISTINCT s.problem_id FROM sighting s
        WHERE s.workspace_id = :workspaceId AND s.result_id = ANY(CAST(:resultIds AS uuid[]))
        """, nativeQuery = true)
    List<UUID> findSightedIds(@Param("workspaceId") long workspaceId, @Param("resultIds") UUID[] resultIds);

    /**
     * Deletes the ones among {@code problems} that no result sights any more: a problem goes with the last result that
     * says something about it. The caller holds the lock of each problem's item, so no admission adds a sighting.
     */
    @Modifying
    @Query(value = """
        DELETE FROM problem p WHERE p.workspace_id = :workspaceId AND p.id = ANY(CAST(:problems AS uuid[]))
          AND NOT EXISTS(SELECT 1 FROM sighting s WHERE s.workspace_id = p.workspace_id AND s.problem_id = p.id)
        """, nativeQuery = true)
    int deleteWithoutSighting(@Param("workspaceId") long workspaceId, @Param("problems") UUID[] problems);
}
