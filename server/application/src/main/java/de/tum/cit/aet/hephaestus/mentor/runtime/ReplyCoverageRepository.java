package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@ConditionalOnServerRole
interface ReplyCoverageRepository extends Repository<MentorRequest, UUID> {
    @Modifying
    @Query(value = """
        INSERT INTO reply_coverage (workspace_id, source_key, account_id, request_id, delivery_key, post_ts)
        VALUES (:workspaceId, :sourceKey, :accountId, :requestId, :deliveryKey, :postTs)
        ON CONFLICT (workspace_id, source_key) DO NOTHING
        """, nativeQuery = true)
    int insert(
            @Param("workspaceId") long workspaceId,
            @Param("sourceKey") String sourceKey,
            @Param("accountId") long accountId,
            @Param("requestId") UUID requestId,
            @Param("deliveryKey") String deliveryKey,
            @Param("postTs") @Nullable String postTs);

    @Query(value = """
        SELECT delivery_key FROM reply_coverage
        WHERE workspace_id = :workspaceId AND source_key = :sourceKey FOR UPDATE
        """, nativeQuery = true)
    Optional<String> lockKey(@Param("workspaceId") long workspaceId, @Param("sourceKey") String sourceKey);

    @Modifying
    @Query(value = """
        WITH locked AS MATERIALIZED (
            SELECT source_key FROM reply_coverage
            WHERE workspace_id = :workspaceId AND delivery_key = :deliveryKey
            ORDER BY source_key COLLATE "C" FOR UPDATE
        )
        UPDATE reply_coverage c SET post_ts = :postTs FROM locked
        WHERE c.workspace_id = :workspaceId AND c.source_key = locked.source_key
        """, nativeQuery = true)
    void markPosted(
            @Param("workspaceId") long workspaceId,
            @Param("deliveryKey") String deliveryKey,
            @Param("postTs") String postTs);

    @Modifying
    @Query(value = """
        DELETE FROM reply_coverage
        WHERE workspace_id = :workspaceId AND source_key = :sourceKey AND delivery_key = :deliveryKey
          AND post_ts IS NULL
        """, nativeQuery = true)
    int uncover(
            @Param("workspaceId") long workspaceId,
            @Param("sourceKey") String sourceKey,
            @Param("deliveryKey") String deliveryKey);

    @Modifying
    @Query(value = """
        UPDATE reply_coverage SET post_ts = :postTs WHERE workspace_id = :workspaceId AND source_key = :sourceKey
        """, nativeQuery = true)
    void updatePost(
            @Param("workspaceId") long workspaceId,
            @Param("sourceKey") String sourceKey,
            @Param("postTs") String postTs);
}
