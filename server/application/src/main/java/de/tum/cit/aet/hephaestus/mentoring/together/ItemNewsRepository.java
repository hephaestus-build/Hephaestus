package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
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
}
