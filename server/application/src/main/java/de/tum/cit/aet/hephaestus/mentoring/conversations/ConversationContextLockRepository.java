package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.mentoring.sessions.SessionRecord;
import jakarta.persistence.QueryHint;
import org.hibernate.jpa.HibernateHints;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * The advisory lock of {@link ConversationContextFence}, which has no table. No statement here flushes: a pending write
 * would lock its rows before the fence, against the order of the locks.
 */
@Transactional(readOnly = true)
interface ConversationContextLockRepository extends Repository<SessionRecord, String> {
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @Query(
            value = "SELECT count(*) FROM (SELECT pg_advisory_xact_lock(hashtextextended("
                    + "'conversation-context:' || CAST(:workspaceId AS text), 0))) locked",
            nativeQuery = true)
    long lock(@Param("workspaceId") long workspaceId);

    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @Query(
            value = "SELECT pg_try_advisory_xact_lock(hashtextextended("
                    + "'conversation-context:' || CAST(:workspaceId AS text), 0))",
            nativeQuery = true)
    boolean tryLock(@Param("workspaceId") long workspaceId);

    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @Query(
            value = "SELECT pg_try_advisory_xact_lock_shared(hashtextextended("
                    + "'conversation-context:' || CAST(:workspaceId AS text), 0))",
            nativeQuery = true)
    boolean tryShare(@Param("workspaceId") long workspaceId);

    /** PostgreSQL shows a bigint key as its high half in classid and its low half in objid, with objsubid = 1. */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM pg_locks l
                           WHERE l.locktype = 'advisory' AND l.pid = pg_backend_pid() AND l.granted
                             AND l.mode = 'ExclusiveLock' AND l.objsubid = 1
                             AND ((CAST(l.classid AS bigint) << 32) | CAST(l.objid AS bigint))
                                 = hashtextextended('conversation-context:' || CAST(:workspaceId AS text), 0))
            """, nativeQuery = true)
    boolean holdsLock(@Param("workspaceId") long workspaceId);
}
