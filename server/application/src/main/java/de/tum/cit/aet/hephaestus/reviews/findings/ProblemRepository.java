package de.tum.cit.aet.hephaestus.reviews.findings;

import de.tum.cit.aet.hephaestus.reviews.checks.ProblemHistory;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Problem;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RawCheckAccess
@NamedInterface(name = "problem", propagate = false)
@Transactional(readOnly = true)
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

    /** The ids of the problems that these checks sighted, seen or not: read before the checks are deleted. */
    @Query(value = """
        SELECT DISTINCT s.problem_id FROM\s""" + ProblemHistory.ROWS + """
        s
        WHERE s.workspace_id = :workspaceId AND s.check_id = ANY(CAST(:checkIds AS uuid[]))
        """, nativeQuery = true)
    List<UUID> findSightedIds(@Param("workspaceId") long workspaceId, @Param("checkIds") UUID[] checkIds);

    /**
     * Deletes the ones among {@code problems} that no check sights any more: a problem goes with the last check that
     * says something about it. The caller holds the lock of each problem's item, so no admission adds a finding.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM problem p WHERE p.workspace_id = :workspaceId AND p.id = ANY(CAST(:problems AS uuid[]))
          AND NOT EXISTS(SELECT 1 FROM\s""" + ProblemHistory.ROWS + """
        s WHERE s.workspace_id = p.workspace_id AND s.problem_id = p.id)
        """, nativeQuery = true)
    int deleteWithoutFinding(@Param("workspaceId") long workspaceId, @Param("problems") UUID[] problems);
}
