package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ItemNewsRepository extends Repository<ItemNews, ItemNews.Id> {
    @Transactional
    ItemNews save(ItemNews news);

    @Query("""
            SELECT e FROM ItemNews e WHERE e.workspaceId=:workspace AND e.id.itemId=:item AND e.newsId=:cause
            """)
    Optional<ItemNews> observed(
            @Param("workspace") long workspace, @Param("item") long item, @Param("cause") String cause);

    @Query("""
            SELECT e.id.n FROM ItemNews e
            WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId AND e.newsId = :newsId
            """)
    Optional<Long> numberOf(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("newsId") String newsId);

    @Query("""
            SELECT e FROM ItemNews e
            WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId AND e.id.n > :after ORDER BY e.id.n
            """)
    List<ItemNews> after(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("after") long after);

    /** Who wrote to Hephaestus on the item: the people of {@link Touch#person}. */
    @NativeQuery("""
            SELECT DISTINCT CAST(substr(touch, length('person:') + 1) AS bigint)
            FROM item_news n CROSS JOIN LATERAL unnest(n.touches) touch
            WHERE n.workspace_id=:workspace AND n.item_id=:item AND starts_with(touch, 'person:')
            """)
    List<Long> writers(@Param("workspace") long workspace, @Param("item") long item);

    record Delivery(String input, long number) {}

    @NativeQuery("""
            SELECT CAST(n.delivery AS text), n.n FROM item_news n
            JOIN public.current_item i ON i.workspace_id=n.workspace_id AND i.id=n.item_id
            WHERE n.workspace_id=:workspace AND n.item_id=:item AND n.news_id=:cause AND n.delivery_id=:id
            AND i.acting AND i.connection_id=CAST(n.delivery->>'connection' AS bigint)
            AND n.decided_at IS NULL
            """)
    Optional<Delivery> pending(
            @Param("workspace") long workspace,
            @Param("item") long item,
            @Param("cause") String cause,
            @Param("id") UUID id);

    record Question(
            String cause,
            @Nullable UUID firstDelivery,
            @Nullable String refusedCall) {}

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE item_news SET refused_reply_call=:call
            WHERE workspace_id=:workspace AND item_id=:item AND delivery_id=:id
              AND decided_at IS NULL AND refused_reply_call IS NULL
            """)
    int refuse(
            @Param("workspace") long workspace,
            @Param("item") long item,
            @Param("id") UUID id,
            @Param("call") String call);

    @Transactional(propagation = Propagation.MANDATORY)
    @NativeQuery("""
            SELECT n.news_id, (
                SELECT prior.delivery_id FROM item_news prior
                WHERE prior.workspace_id=n.workspace_id AND prior.item_id=n.item_id AND prior.n<n.n
                    AND prior.delivery->>'connection'=n.delivery->>'connection'
                    AND prior.delivery->>'thread'=n.delivery->>'thread'
                    AND prior.delivery->>'message'=n.delivery->>'message'
                    AND prior.delivery->>'effect' IN ('TURN','CLARIFY','RECHECK')
                ORDER BY prior.n LIMIT 1
            ), n.refused_reply_call
            FROM item_news n WHERE n.workspace_id=:workspace AND n.item_id=:item AND n.delivery_id=:id
            AND CAST(n.delivery->>'connection' AS bigint)=:connection AND n.delivery->>'message'=:message
            AND n.delivery->>'thread'=:thread AND n.delivery->>'version'=:version
            AND n.delivery->>'effect' IN ('TURN','CLARIFY','RECHECK') AND n.decided_at IS NULL FOR UPDATE OF n
            """)
    Optional<Question> question(
            @Param("workspace") long workspace,
            @Param("item") long item,
            @Param("id") UUID id,
            @Param("connection") long connection,
            @Param("message") String message,
            @Param("thread") String thread,
            @Param("version") String version);

    @NativeQuery("""
            SELECT CAST(n.delivery AS text) FROM item_news n
            WHERE n.workspace_id=:workspace AND n.item_id=:item AND n.delivery_id=:id
            """)
    Optional<String> delivery(@Param("workspace") long workspace, @Param("item") long item, @Param("id") UUID id);

    @NativeQuery("""
            SELECT CAST(n.delivery AS text) FROM item_news n
            WHERE n.workspace_id=:workspace AND n.item_id=:item AND n.delivery_id=:id
            AND NOT EXISTS (SELECT FROM item_news prior
                WHERE prior.workspace_id=n.workspace_id AND prior.item_id=n.item_id AND prior.n<n.n
                    AND prior.delivery->>'connection'=n.delivery->>'connection'
                    AND prior.delivery->>'thread'=n.delivery->>'thread'
                    AND prior.delivery->>'message'=n.delivery->>'message'
                    AND prior.delivery->>'effect' IN ('TURN','CLARIFY','RECHECK'))
            """)
    Optional<String> firstQuestion(@Param("workspace") long workspace, @Param("item") long item, @Param("id") UUID id);

    @WorkspaceAgnostic("The monitor reads the time of the oldest open question across all workspaces.")
    @NativeQuery("SELECT public.oldest_open_question()")
    Optional<Instant> oldestQuestion();

    @Transactional(propagation = Propagation.MANDATORY)
    @NativeQuery("""
            SELECT n.news_id FROM item_news n
            WHERE n.workspace_id=:workspace AND n.item_id=:item AND n.delivery_id=:id AND n.news_id=:cause
            AND n.delivery->>'effect'='RECHECK' AND n.decided_at IS NULL
            AND CAST(n.delivery->>'connection' AS bigint)=:connection
            FOR UPDATE OF n
            """)
    Optional<String> objection(
            @Param("workspace") long workspace,
            @Param("item") long item,
            @Param("id") UUID id,
            @Param("cause") String cause,
            @Param("connection") long connection);

    @NativeQuery("""
            SELECT EXISTS (SELECT FROM item_news n JOIN public.current_item i ON i.workspace_id=n.workspace_id AND i.id=n.item_id
            WHERE n.workspace_id=:workspace AND n.item_id=:item AND n.delivery_id=:id AND n.news_id=:cause
            AND n.decided_at IS NULL AND CAST(n.delivery->>'connection' AS bigint)=:connection
            AND i.connection_id=:connection)
            """)
    boolean answering(
            @Param("workspace") long workspace,
            @Param("item") long item,
            @Param("id") UUID id,
            @Param("cause") String cause,
            @Param("connection") long connection);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE item_news SET decided_at=:at
            WHERE workspace_id=:workspace AND item_id=:item AND delivery_id=:id AND decided_at IS NULL
            """)
    int decide(
            @Param("at") Instant at,
            @Param("workspace") long workspace,
            @Param("item") long item,
            @Param("id") UUID id);
}
