package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.Commit;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Before the first attempt there is no GitHub row. A commit can reach Git through a clone alone. */
@Transactional(readOnly = true)
public interface GitHubCommitMetadata extends Repository<Commit, Long> {
    enum State {
        PENDING,
        FAILED,
        COMPLETED,
        PAGE_LIMIT
    }

    @WorkspaceAgnostic("GitHub selects pending metadata of a single repository in its sync")
    @Query(value = """
        SELECT c.sha FROM git.commit c
        JOIN github.repository r ON r.id = c.repository_id
        LEFT JOIN github.commit g ON g.commit_id = c.id
        WHERE c.repository_id = :repositoryId
          AND (g.commit_id IS NULL OR g.metadata_state IN ('PENDING', 'FAILED'))
        ORDER BY CASE WHEN g.metadata_state = 'FAILED' THEN 1 ELSE 0 END, c.id DESC
        """, nativeQuery = true)
    List<String> findShasForMetadata(@Param("repositoryId") Long repositoryId);

    /** A concurrent webhook or sync that fails must not reopen a finished commit. */
    @Modifying
    @Transactional
    @WorkspaceAgnostic("GitHub records the outcome for the commits of the repository it read")
    @Query(value = """
        INSERT INTO github.commit AS g (commit_id, repository_id, metadata_state)
        SELECT c.id, c.repository_id, :#{#state.name()} FROM git.commit c
        WHERE c.repository_id = :repositoryId AND c.sha IN (:shas)
        ORDER BY c.id
        ON CONFLICT (commit_id) DO UPDATE SET metadata_state = EXCLUDED.metadata_state
        WHERE g.metadata_state IN ('PENDING', 'FAILED')
        """, nativeQuery = true)
    void recordMetadataState(
            @Param("repositoryId") Long repositoryId, @Param("shas") List<String> shas, @Param("state") State state);
}
