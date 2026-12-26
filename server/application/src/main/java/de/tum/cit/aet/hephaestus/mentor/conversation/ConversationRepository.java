package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ConversationRepository extends JpaRepository<Conversation, UUID> {

    /** The workspaces the account is a member of. */
    @WorkspaceAgnostic("An account-wide AI choice reaches every workspace of the account")
    @Query(value = "SELECT workspace_id FROM membership WHERE account_id = :accountId", nativeQuery = true)
    List<Long> findMemberWorkspaceIds(@Param("accountId") long accountId);

    Optional<Conversation> findByIdAndWorkspaceId(UUID id, Long workspaceId);

    /** The account's main conversation in the workspace; the partial unique index allows at most one. */
    @Query("""
            SELECT c FROM Conversation c
            WHERE c.workspaceId = :workspaceId AND c.accountId = :accountId AND c.parentConversationId IS NULL
            """)
    Optional<Conversation> findMain(@Param("workspaceId") Long workspaceId, @Param("accountId") Long accountId);

    boolean existsByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackUserIdNot(
            long workspaceId, String teamId, String channelId, String userId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAudience(
                c.slackTeamId, c.slackChannelId, c.slackUserId)
            FROM Conversation c
            WHERE c.workspaceId = :workspaceId AND c.accountId = :accountId AND c.parentConversationId IS NULL
              AND c.slackTeamId IS NOT NULL AND c.slackChannelId IS NOT NULL AND c.slackUserId IS NOT NULL
            """)
    Optional<ConversationAudience> findMainAudience(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    Optional<Conversation> findByWorkspaceIdAndParentEntryId(Long workspaceId, UUID parentEntryId);

    /** Moves the read marker of a main conversation to {@code at}, and never back. */
    @Modifying
    @Query("""
            UPDATE Conversation c SET c.lastReadAt = :at
            WHERE c.id = :id AND c.workspaceId = :workspaceId AND c.parentConversationId IS NULL
              AND (c.lastReadAt IS NULL OR c.lastReadAt < :at)
            """)
    int markRead(@Param("id") UUID id, @Param("workspaceId") Long workspaceId, @Param("at") Instant at);

    /** The read marker of a conversation as committed now, not as an earlier read of the row found it. */
    @Query("SELECT c.lastReadAt FROM Conversation c WHERE c.id = :id AND c.workspaceId = :workspaceId")
    @Nullable
    Instant findLastReadAt(@Param("id") UUID id, @Param("workspaceId") Long workspaceId);

    List<Conversation> findByWorkspaceIdAndParentConversationId(Long workspaceId, UUID parentConversationId);

    /**
     * Holds the conversation row until the transaction ends, so appends to one conversation take their sequence
     * numbers one at a time on every replica. Foreign-key checks of new entries only share the row.
     */
    @Query(
            value = "SELECT * FROM conversation WHERE id = :id AND workspace_id = :workspaceId FOR NO KEY UPDATE",
            nativeQuery = true)
    Optional<Conversation> lockByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") Long workspaceId);

    /**
     * Hides the main conversation's placeholders erased at or before {@code through}
     * ({@code ConversationEntryRepository#CLEARED}). The marker only moves forward.
     * A query, not the entity: a redaction clears the persistence context, which detaches a loaded conversation.
     *
     * @return {@code 1} when the marker moved
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Conversation c SET c.clearedThrough = :through
            WHERE c.id = :id AND c.workspaceId = :workspaceId AND c.parentConversationId IS NULL
              AND (c.clearedThrough IS NULL OR c.clearedThrough < :through)
            """)
    int clearThrough(@Param("id") UUID id, @Param("workspaceId") Long workspaceId, @Param("through") Instant through);

    /** The developer's account a conversation belongs to, read without loading the conversation. */
    @Query("SELECT c.accountId FROM Conversation c WHERE c.id = :id AND c.workspaceId = :workspaceId")
    Optional<Long> findAccountIdByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") Long workspaceId);

    /** Shares the conversation row until the transaction ends: a writer that locks the row waits. */
    @Query(
            value = "SELECT id FROM conversation WHERE id = :id AND workspace_id = :workspaceId FOR SHARE",
            nativeQuery = true)
    Optional<UUID> shareByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") Long workspaceId);

    /**
     * Shares the main conversation row of the turn's tree until the transaction ends. A redaction locks it before it
     * changes an entry of the tree ({@code ConversationEntryRepository#lockTreesOf}), so it waits.
     */
    @Query(value = """
            SELECT c.id FROM conversation c
            WHERE c.workspace_id = :workspaceId
              AND c.id = (
                SELECT COALESCE(t.parent_conversation_id, t.id)
                FROM conversation_turn ct JOIN conversation t ON t.id = ct.conversation_id
                WHERE ct.id = :turnId AND ct.workspace_id = :workspaceId)
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> shareTreeOfTurn(@Param("workspaceId") long workspaceId, @Param("turnId") UUID turnId);

    /** As {@link #shareTreeOfTurn}, for the trees that hold the entries. */
    @Query(value = """
            SELECT c.id FROM conversation c
            WHERE c.workspace_id = :workspaceId
              AND c.id IN (
                SELECT COALESCE(t.parent_conversation_id, t.id)
                FROM conversation_entry e JOIN conversation t ON t.id = e.conversation_id
                WHERE e.id IN (:entryIds) AND e.workspace_id = :workspaceId)
            ORDER BY c.id FOR SHARE
            """, nativeQuery = true)
    List<UUID> shareTreesOfEntries(
            @Param("workspaceId") long workspaceId, @Param("entryIds") Collection<UUID> entryIds);

    /** A transaction-scoped advisory lock on {@code key}; reads no rows. */
    @WorkspaceAgnostic("Takes an advisory lock and reads no table")
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))) locked", nativeQuery = true)
    int lockScope(@Param("key") String key);

    @Query("SELECT c.id FROM Conversation c WHERE c.workspaceId = :workspaceId AND c.accountId = :accountId")
    List<UUID> findTreeIds(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    /** Reads from the database even if the caller already loaded the main conversation. */
    @Query("""
            SELECT c.scopeEpoch FROM Conversation c
            WHERE c.workspaceId = :workspaceId AND c.accountId = :accountId AND c.parentConversationId IS NULL
            """)
    Optional<Long> readScopeEpoch(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @Modifying
    @Query("""
            UPDATE Conversation c SET c.scopeEpoch = c.scopeEpoch + 1
            WHERE c.workspaceId = :workspaceId AND c.accountId = :accountId AND c.parentConversationId IS NULL
            """)
    int advanceScopeEpoch(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @WorkspaceAgnostic("Takes an advisory lock and reads no table")
    @Query(
            value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock_shared(hashtextextended(:key, 0))) locked",
            nativeQuery = true)
    int shareHistory(@Param("key") String key);

    /**
     * Whether this transaction holds the advisory lock on {@code key} exclusively. PostgreSQL shows a {@code bigint}
     * key as its high half in {@code classid} and its low half in {@code objid}, both unsigned, with
     * {@code objsubid = 1}.
     */
    @WorkspaceAgnostic("Reads this session's advisory locks and no table")
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM pg_locks l
                           WHERE l.locktype = 'advisory' AND l.pid = pg_backend_pid() AND l.granted
                             AND l.mode = 'ExclusiveLock' AND l.objsubid = 1
                             AND ((l.classid::bigint << 32) | l.objid::bigint) = hashtextextended(:key, 0))
            """, nativeQuery = true)
    boolean holdsExclusively(@Param("key") String key);

    /** {@link #lockScope} without waiting: {@code false} while another transaction holds the lock. */
    @WorkspaceAgnostic("Takes an advisory lock and reads no table")
    @Query(value = "SELECT pg_try_advisory_xact_lock(hashtextextended(:key, 0))", nativeQuery = true)
    boolean tryLockScope(@Param("key") String key);

    /** {@link #shareHistory} without waiting: {@code false} while another transaction holds the lock exclusively. */
    @WorkspaceAgnostic("Takes an advisory lock and reads no table")
    @Query(value = "SELECT pg_try_advisory_xact_lock_shared(hashtextextended(:key, 0))", nativeQuery = true)
    boolean tryShare(@Param("key") String key);

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE Conversation c SET c.slackTeamId = NULL, c.slackUserId = NULL, c.slackChannelId = NULL
            WHERE c.workspaceId = :workspaceId AND c.slackTeamId IS NOT NULL
            """)
    int clearSlackIdentitiesByWorkspaceId(@Param("workspaceId") Long workspaceId);

    /**
     * Deletes the conversations of a purged workspace, with their entries and turns, of every person, and the kept places
     * of its deleted feedback copies, through the owner function {@code person_row_sweep}.
     *
     * @return how many rows it deleted
     */
    @Query(
            value = "SELECT public.person_row_sweep('WORKSPACE_PURGE', :workspaceId, CAST(NULL AS bigint),"
                    + " CAST(NULL AS timestamptz))",
            nativeQuery = true)
    int purgeWorkspace(@Param("workspaceId") long workspaceId);
}
