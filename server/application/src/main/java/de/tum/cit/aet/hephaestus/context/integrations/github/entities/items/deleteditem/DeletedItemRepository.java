package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Only {@link DeletedItems} calls it: a read or a write without the lock can miss a concurrent one. */
@WorkspaceAgnostic(
        "SCM mirror rows are shared across workspaces; callers take the repository from the event or the sync")
@Transactional(readOnly = true)
interface DeletedItemRepository extends Repository<DeletedItem, DeletedItem.Key> {

    String LOCK_KEY = "(hashtextextended('deleted-item:' || CAST(:repositoryId AS text) || ':' || :kind || ':'"
            + " || CAST(:nativeId AS text), 0))";

    @Query(value = "SELECT count(pg_advisory_xact_lock_shared" + LOCK_KEY + ")", nativeQuery = true)
    long lockToStore(
            @Param("repositoryId") long repositoryId, @Param("kind") String kind, @Param("nativeId") long nativeId);

    @Query(value = "SELECT count(pg_advisory_xact_lock" + LOCK_KEY + ")", nativeQuery = true)
    long lockToDelete(
            @Param("repositoryId") long repositoryId, @Param("kind") String kind, @Param("nativeId") long nativeId);

    /** The complete key as one tuple is the form that the tenancy check accepts for a read of a shared row. */
    @Query(value = """
            SELECT count(*) FROM github.deleted_item d
            WHERE (d.repository_id, d.kind, d.native_id) IN ((:repositoryId, :kind, :nativeId))
            """, nativeQuery = true)
    long count(@Param("repositoryId") long repositoryId, @Param("kind") String kind, @Param("nativeId") long nativeId);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "Records the provider's ID of an item deleted in one shared repository, taken from the event or sync")
    @Modifying
    @Query(value = """
            INSERT INTO github.deleted_item (repository_id, kind, native_id) VALUES (:repositoryId, :kind, :nativeId)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insert(@Param("repositoryId") long repositoryId, @Param("kind") String kind, @Param("nativeId") long nativeId);
}
