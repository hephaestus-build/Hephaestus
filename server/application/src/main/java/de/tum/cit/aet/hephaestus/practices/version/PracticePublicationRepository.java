package de.tum.cit.aet.hephaestus.practices.version;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Row security hides every row from a transaction that is not bound to the workspace. */
@Transactional(readOnly = true)
interface PracticePublicationRepository extends JpaRepository<PracticePublication, Long> {
    List<PracticePublication> findByWorkspaceIdAndPracticeVersionIdIn(long workspaceId, Collection<Long> versionIds);

    /** The meaning of the version with the same check that was in use last. */
    @Query("""
        SELECT same.meaningKey FROM PracticeVersion asked
        JOIN PracticeVersion same ON same.workspaceId = :workspaceId AND same.practice.id = asked.practice.id
          AND same.id <> asked.id AND same.reviewDigest = asked.reviewDigest
          AND same.workflowVersionId IS NOT DISTINCT FROM asked.workflowVersionId
          AND same.workflowPracticeKey IS NOT DISTINCT FROM asked.workflowPracticeKey
        JOIN PracticeVersionUse used ON used.workspaceId = :workspaceId AND used.practiceVersionId = same.id
        WHERE asked.workspaceId = :workspaceId AND asked.id = :versionId
        ORDER BY used.id DESC LIMIT 1
        """)
    Optional<Long> lastMeaningOfTheSameCheck(long workspaceId, long versionId);

    /** The database refuses this for a version that is published or was in use. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value =
                    "UPDATE practice_version SET meaning_key = :key WHERE workspace_id = :workspaceId AND id = :versionId",
            nativeQuery = true)
    void setMeaningKey(long workspaceId, long versionId, long key);
}
