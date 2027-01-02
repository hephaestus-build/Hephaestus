package de.tum.cit.aet.hephaestus.mentoring.conversations;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The advisory lock of {@link ConversationContextFence}, which has no table. No statement here flushes: a pending write
 * would lock its rows before the fence, against the order of the locks.
 */
@Repository
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ConversationContextLockRepository {
    private final JdbcClient jdbc;

    public long lock(long workspaceId) {
        return jdbc.sql("SELECT count(*) FROM (SELECT pg_advisory_xact_lock(hashtextextended("
                        + "'conversation-context:' || CAST(:workspaceId AS text), 0))) locked")
                .param("workspaceId", workspaceId)
                .query(Long.class)
                .single();
    }

    public boolean tryLock(long workspaceId) {
        return jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtextextended("
                        + "'conversation-context:' || CAST(:workspaceId AS text), 0))")
                .param("workspaceId", workspaceId)
                .query(Boolean.class)
                .single();
    }

    public boolean tryShare(long workspaceId) {
        return jdbc.sql("SELECT pg_try_advisory_xact_lock_shared(hashtextextended("
                        + "'conversation-context:' || CAST(:workspaceId AS text), 0))")
                .param("workspaceId", workspaceId)
                .query(Boolean.class)
                .single();
    }

    /** PostgreSQL shows a bigint key as its high half in classid and its low half in objid, with objsubid = 1. */
    public boolean holdsLock(long workspaceId) {
        return jdbc.sql("""
            SELECT EXISTS (SELECT 1 FROM pg_locks l
                           WHERE l.locktype = 'advisory' AND l.pid = pg_backend_pid() AND l.granted
                             AND l.mode = 'ExclusiveLock' AND l.objsubid = 1
                             AND ((CAST(l.classid AS bigint) << 32) | CAST(l.objid AS bigint))
                                 = hashtextextended('conversation-context:' || CAST(:workspaceId AS text), 0))
            """)
                .param("workspaceId", workspaceId)
                .query(Boolean.class)
                .single();
    }
}
