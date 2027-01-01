package de.tum.cit.aet.hephaestus.context.commands.declared;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ToolActionRows extends Repository<ToolAction, ToolAction.Key> {
    /** One stored action, as a read gives it. */
    record Stored(
            String key,
            String tool,
            String name,
            long connectionId,
            String itemKind,
            String item,
            @Nullable String targetKey,
            ActionOutcome outcome,
            @Nullable String nativeId,
            @Nullable String reason,
            Instant createdAt,
            @Nullable Instant endedAt) {}

    String STORED = """
            select new de.tum.cit.aet.hephaestus.context.commands.declared.ToolActionRows$Stored(
                a.key, a.tool, a.name, a.connectionId, a.itemKind, a.item, a.targetKey, a.outcome, a.nativeId,
                a.reason, a.createdAt, a.endedAt)
              from ToolAction a
            """;

    @Transactional
    ToolAction save(ToolAction action);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ToolAction a where a.workspaceId = :workspaceId and a.key = :key")
    Optional<ToolAction> lock(long workspaceId, String key);

    @Query(STORED + " where a.workspaceId = :workspaceId and a.key = :key")
    Optional<Stored> find(long workspaceId, String key);

    @Query(STORED + " where a.workspaceId = :workspaceId and a.key in :keys")
    List<Stored> among(long workspaceId, Collection<String> keys);

    @Query(STORED + """
             where a.workspaceId = :workspaceId and a.connectionId = :connectionId and a.itemKind = :itemKind
               and a.item = :item
             order by a.createdAt, a.key
            """)
    List<Stored> onItem(long workspaceId, long connectionId, String itemKind, String item);

    /** Whether an attempt holds an outbox action whose key starts with the prefix, and started its write. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM agent_action
             WHERE workspace_id = :workspaceId AND starts_with(idempotency_key, :prefix)
               AND write_started_at IS NOT NULL AND state = 'EXECUTING' AND leased_until > clock_timestamp())
            """, nativeQuery = true)
    boolean anyWriteRuns(long workspaceId, String prefix);

    /** How many outbox actions whose key starts with the prefix started their write and have not ended. */
    @Query(value = """
            SELECT COUNT(*) FROM agent_action
             WHERE workspace_id = :workspaceId AND starts_with(idempotency_key, :prefix)
               AND write_started_at IS NOT NULL AND ended_at IS NULL
            """, nativeQuery = true)
    int countStartedWrites(long workspaceId, String prefix);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "DELETE FROM tool_action WHERE workspace_id = :workspaceId AND action_key = ANY(:keys)",
            nativeQuery = true)
    int erase(long workspaceId, String[] keys);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM tool_action WHERE workspace_id = :workspaceId", nativeQuery = true)
    int eraseWorkspace(long workspaceId);
}
