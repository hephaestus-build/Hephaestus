package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@ConditionalOnServerRole
interface ReplyCoverageRepository extends Repository<MentorRequest, UUID> {
    @Query(value = """
        SELECT r.id FROM mentor_request r
        JOIN mentor_source s ON s.id = r.source_id AND s.account_id = r.account_id AND s.owner_kind = 'PERSONAL'
        WHERE s.workspace_id = :workspaceId
          AND r.account_id = :accountId AND r.owner_kind = 'PERSONAL' AND r.id = :requestId
        FOR UPDATE OF r
        """, nativeQuery = true)
    Optional<UUID> lockRequest(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("requestId") UUID requestId);

    /**
     * The request of the person's live Slack question with this source, locked whatever the request's state. Nothing
     * when the source is not there or is a delete's tombstone.
     */
    @Query(value = """
            SELECT r.id FROM mentor_source s
            JOIN mentor_request r ON r.account_id = s.account_id AND r.source_id = s.id
            WHERE s.account_id = :account AND s.owner_kind = 'PERSONAL' AND s.transport = 'SLACK' AND s.state = 'LIVE'
                AND s.workspace_id = :workspace AND s.container_id = :channel AND s.native_message_id = :ts
                AND r.owner_kind = 'PERSONAL' AND r.kind = 'MESSAGE'
            FOR UPDATE OF r
            """, nativeQuery = true)
    Optional<UUID> lockQuestion(
            @Param("account") long account,
            @Param("workspace") long workspace,
            @Param("channel") String channel,
            @Param("ts") String ts);

    @Query(value = """
        SELECT r.id FROM reply_coverage c
        JOIN mentor_request r ON r.account_id = c.account_id AND r.owner_kind = 'PERSONAL' AND r.id = c.request_id
        WHERE c.workspace_id = :workspaceId AND c.source_key = :sourceKey AND c.delivery_key = :deliveryKey
        FOR UPDATE OF r
        """, nativeQuery = true)
    Optional<UUID> lockCoveredRequest(
            @Param("workspaceId") long workspaceId,
            @Param("sourceKey") String sourceKey,
            @Param("deliveryKey") String deliveryKey);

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
        WHERE workspace_id = :workspaceId AND source_key = :sourceKey
        """, nativeQuery = true)
    Optional<String> findKey(@Param("workspaceId") long workspaceId, @Param("sourceKey") String sourceKey);

    @Query(value = """
        SELECT source_key FROM reply_coverage WHERE workspace_id = :workspaceId AND delivery_key = :deliveryKey
        """, nativeQuery = true)
    List<String> findSourceKeys(@Param("workspaceId") long workspaceId, @Param("deliveryKey") String deliveryKey);

    @Modifying
    @Query(value = """
        UPDATE reply_coverage SET post_ts = :postTs
        WHERE workspace_id = :workspaceId AND source_key = :sourceKey AND delivery_key = :deliveryKey
          AND request_id = :requestId
        """, nativeQuery = true)
    void markPosted(
            @Param("workspaceId") long workspaceId,
            @Param("sourceKey") String sourceKey,
            @Param("deliveryKey") String deliveryKey,
            @Param("requestId") UUID requestId,
            @Param("postTs") String postTs);

    @Modifying
    @Query(value = """
        DELETE FROM reply_coverage
        WHERE workspace_id = :workspaceId AND source_key = :sourceKey AND delivery_key = :deliveryKey
          AND request_id = :requestId
          AND post_ts IS NULL
        """, nativeQuery = true)
    int uncover(
            @Param("workspaceId") long workspaceId,
            @Param("sourceKey") String sourceKey,
            @Param("deliveryKey") String deliveryKey,
            @Param("requestId") UUID requestId);

    @Modifying
    @Query(value = """
        UPDATE reply_coverage SET post_ts = :postTs WHERE workspace_id = :workspaceId AND source_key = :sourceKey
        """, nativeQuery = true)
    void updatePost(
            @Param("workspaceId") long workspaceId,
            @Param("sourceKey") String sourceKey,
            @Param("postTs") String postTs);
}
