package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface WorkspaceJoinLinkRepository extends JpaRepository<WorkspaceJoinLink, Long> {
    @Query(
            value =
                    "SELECT * FROM workspace_join_link WHERE workspace_id = :workspaceId AND expires_at > clock_timestamp()",
            nativeQuery = true)
    Optional<WorkspaceJoinLink> current(@Param("workspaceId") long workspaceId);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM workspace_join_link l
            WHERE l.workspace_id = :workspaceId AND l.token = :token AND l.expires_at > clock_timestamp()
            AND NOT EXISTS (SELECT 1 FROM membership m WHERE m.workspace_id = l.workspace_id
                AND m.account_id = :accountId AND m.blocked_join_link_at = l.created_at))
            """, nativeQuery = true)
    boolean admits(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("token") String token);

    @Modifying
    @Query(value = """
            INSERT INTO workspace_join_link(workspace_id, token, created_at, expires_at)
            VALUES (:workspaceId, :token, clock_timestamp(), clock_timestamp() + interval '30 days')
            ON CONFLICT (workspace_id) DO UPDATE SET token = excluded.token, created_at = excluded.created_at,
                expires_at = excluded.expires_at
            """, nativeQuery = true)
    void replace(@Param("workspaceId") long workspaceId, @Param("token") String token);

    @Modifying
    @Query(value = "DELETE FROM workspace_join_link WHERE workspace_id = :workspaceId", nativeQuery = true)
    int revoke(@Param("workspaceId") long workspaceId);

    @WorkspaceAgnostic("A recovery start ends every workspace join link")
    @Modifying
    @Transactional
    @Query(value = "DELETE FROM workspace_join_link", nativeQuery = true)
    int deleteAllLinks();
}
