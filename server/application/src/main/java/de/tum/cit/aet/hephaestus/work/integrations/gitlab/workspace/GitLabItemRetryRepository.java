package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface GitLabItemRetryRepository extends Repository<GitLabItemRetry, GitLabItemRetry.Key> {
    @Modifying
    @NativeQuery("""
            INSERT INTO gitlab_item_retry (workspace_id, monitor_id, kind, iid, last_attempt_at)
            VALUES (:workspaceId, :monitorId, :kind, :iid, statement_timestamp())
            ON CONFLICT (workspace_id, monitor_id, kind, iid)
            DO UPDATE SET last_attempt_at = EXCLUDED.last_attempt_at
            """)
    void failed(
            @Param("workspaceId") long workspaceId,
            @Param("monitorId") long monitorId,
            @Param("kind") String kind,
            @Param("iid") int iid);

    @Query("""
            SELECT r.iid FROM GitLabItemRetry r
            WHERE r.workspaceId = :workspaceId AND r.monitorId = :monitorId AND r.kind = :kind
            ORDER BY r.lastAttemptAt, r.iid LIMIT :pageSize
            """)
    List<Integer> oldest(
            @Param("workspaceId") long workspaceId,
            @Param("monitorId") long monitorId,
            @Param("kind") SyncCursorKind kind,
            @Param("pageSize") int pageSize);

    @Modifying
    @Query("""
            DELETE FROM GitLabItemRetry r
            WHERE r.workspaceId = :workspaceId AND r.monitorId = :monitorId AND r.kind = :kind AND r.iid IN :numbers
            """)
    void resolved(
            @Param("workspaceId") long workspaceId,
            @Param("monitorId") long monitorId,
            @Param("kind") SyncCursorKind kind,
            @Param("numbers") Collection<Integer> numbers);

    @Modifying
    @NativeQuery("""
            UPDATE gitlab_item_retry SET last_attempt_at = statement_timestamp()
            WHERE workspace_id = :workspaceId AND monitor_id = :monitorId AND kind = :kind AND iid IN (:numbers)
            """)
    void attempted(
            @Param("workspaceId") long workspaceId,
            @Param("monitorId") long monitorId,
            @Param("kind") String kind,
            @Param("numbers") Collection<Integer> numbers);

    long countByWorkspaceId(long workspaceId);
}
