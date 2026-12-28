package de.tum.cit.aet.hephaestus.mentor.conversation;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The rows of a review's discussion, as a reader reads them. */
interface TeamDiscussionRepository extends Repository<TeamMessage, UUID> {

    @NativeQuery("SELECT id, team_id FROM team_thread WHERE workspace_id = :workspaceId AND review_id =" + " :reviewId")
    Optional<ThreadRow> findThread(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** One review has at most one feedback message, so its position is always the first. */
    @NativeQuery("""
        SELECT m.id, 1::bigint AS seq, m.status, m.body, m.created_at, m.redacted_at
        FROM team_message m
        WHERE m.workspace_id = :workspaceId AND m.thread_id = :threadId AND :after = 0
        LIMIT :limit
        """)
    List<MessageRow> findPage(
            @Param("workspaceId") long workspaceId,
            @Param("threadId") UUID threadId,
            @Param("after") long after,
            @Param("limit") int limit);

    @NativeQuery("""
        SELECT s.message_id, s.ordinal, s.kind, s.ref_id, s.cited, s.anchor_snapshot_id, s.anchor_element_id
        FROM team_message_source s
        WHERE s.workspace_id = :workspaceId AND s.team_id = :teamId AND s.message_id IN (:messageIds)
        ORDER BY s.message_id, s.ordinal
        """)
    List<SourceRow> findSources(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("messageIds") Collection<UUID> messageIds);

    record ThreadRow(UUID id, UUID teamId) {}

    record MessageRow(
            UUID id,
            long seq,
            String status,
            @Nullable String body,
            Instant createdAt,
            @Nullable Instant redactedAt) {}

    record SourceRow(
            UUID messageId,
            int ordinal,
            String kind,
            String refId,
            boolean cited,
            @Nullable UUID anchorSnapshotId,
            @Nullable String anchorElementId) {}
}
