package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface SessionItemReadRepository extends Repository<SessionItemRead, SessionItemRead.Id> {
    /** An item of the session with the number up to which it has read. */
    record Followed(long itemId, long read) {}

    /** A second call with a lower number changes nothing. An item of another workspace gets no row. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO session_item_read(item_id, workspace_id, session, n)
            SELECT h.item_id, h.workspace_id, :session, LEAST(:n, h.n) FROM item_news_head h
            WHERE h.item_id = :itemId AND h.workspace_id = :workspaceId
            ON CONFLICT (item_id, session) DO UPDATE SET n = GREATEST(session_item_read.n, EXCLUDED.n)
            """)
    void read(
            @Param("workspaceId") long workspaceId,
            @Param("session") String session,
            @Param("itemId") long itemId,
            @Param("n") long n);

    /** The item of a shared session, if it has news. */
    @NativeQuery("""
            SELECT h.item_id, COALESCE(r.n, 0) FROM item_news_head h
            LEFT JOIN session_item_read r ON r.item_id = h.item_id AND r.session = :session
            WHERE h.workspace_id = :workspaceId AND h.item_id = :itemId AND h.n > COALESCE(r.n, 0)
            """)
    List<Followed> unreadOfItem(
            @Param("workspaceId") long workspaceId, @Param("session") String session, @Param("itemId") long itemId);

    /** The items whose plan has an entry for the person, if they have news. */
    @NativeQuery("""
            SELECT h.item_id, COALESCE(r.n, 0) FROM item_news_head h
            LEFT JOIN session_item_read r ON r.item_id = h.item_id AND r.session = :session
            WHERE h.workspace_id = :workspaceId AND h.n > COALESCE(r.n, 0)
              AND EXISTS (SELECT FROM feedback_delivery e
                          WHERE e.item_id = h.item_id AND e.workspace_id = h.workspace_id AND e.account_id = :accountId)
            ORDER BY h.item_id
            """)
    List<Followed> unreadOfPerson(
            @Param("workspaceId") long workspaceId,
            @Param("session") String session,
            @Param("accountId") long accountId);
}
