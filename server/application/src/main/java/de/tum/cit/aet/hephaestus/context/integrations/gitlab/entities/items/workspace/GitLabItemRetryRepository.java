package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface GitLabItemRetryRepository extends Repository<GitLabItemRetry, GitLabItemRetry.Key> {
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO gitlab.item_retry (workspace_id, connected_project_id, kind, iid, last_attempt_at)
            VALUES (:workspaceId, :connectedProjectId, :kind, :iid, statement_timestamp())
            ON CONFLICT (connected_project_id, kind, iid)
            DO UPDATE SET last_attempt_at = EXCLUDED.last_attempt_at
            """)
    void failed(
            @Param("workspaceId") long workspaceId,
            @Param("connectedProjectId") long connectedProjectId,
            @Param("kind") String kind,
            @Param("iid") int iid);

    @Query("""
            SELECT r.iid FROM GitLabItemRetry r
            WHERE r.workspaceId = :workspaceId AND r.connectedProjectId = :connectedProjectId AND r.kind = :kind
                AND r.lastAttemptAt < :attemptedBefore
            ORDER BY r.lastAttemptAt, r.iid LIMIT :pageSize
            """)
    List<Integer> oldest(
            @Param("workspaceId") long workspaceId,
            @Param("connectedProjectId") long connectedProjectId,
            @Param("kind") GitLabItemRetry.Kind kind,
            @Param("attemptedBefore") Instant attemptedBefore,
            @Param("pageSize") int pageSize);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
            DELETE FROM GitLabItemRetry r
            WHERE r.workspaceId = :workspaceId AND r.connectedProjectId = :connectedProjectId AND r.kind = :kind AND r.iid IN :numbers
            """)
    void resolved(
            @Param("workspaceId") long workspaceId,
            @Param("connectedProjectId") long connectedProjectId,
            @Param("kind") GitLabItemRetry.Kind kind,
            @Param("numbers") Collection<Integer> numbers);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE gitlab.item_retry SET last_attempt_at = statement_timestamp()
            WHERE workspace_id = :workspaceId AND connected_project_id = :connectedProjectId AND kind = :kind AND iid IN (:numbers)
            """)
    void attempted(
            @Param("workspaceId") long workspaceId,
            @Param("connectedProjectId") long connectedProjectId,
            @Param("kind") String kind,
            @Param("numbers") Collection<Integer> numbers);

    long countByWorkspaceId(long workspaceId);
}
