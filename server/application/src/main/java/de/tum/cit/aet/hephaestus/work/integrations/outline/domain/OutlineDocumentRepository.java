package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineDocumentAccess;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineReaders.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repository for the mirrored {@link OutlineDocument} rows — the only place the agent read path resolves
 * Outline content from; nothing here reaches the Outline API. Every finder carries the {@code workspace_id}
 * predicate the tenancy {@code StatementInspector} requires.
 */
@Transactional(readOnly = true)
public interface OutlineDocumentRepository extends JpaRepository<OutlineDocument, Long> {
    record Binding(long id, long itemId, long connectionId) {}

    @NativeQuery("""
            SELECT id,item_id,connection_id FROM outline.document
            WHERE workspace_id=:workspaceId AND item_id=ANY(CAST(:items AS bigint[]))
            """)
    List<Binding> bindings(long workspaceId, Long[] items);

    @NativeQuery("""
            SELECT id FROM outline.document
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND item_id=:itemId
            """)
    Optional<Long> document(long workspaceId, long connectionId, long itemId);

    default @Nullable Long mirrorId(ItemRef item) {
        if (!item.kind().isDocument() || item.connectionId() == null) return null;
        return document(item.workspaceId(), item.connectionId(), item.itemId()).orElse(null);
    }

    @NativeQuery("""
            SELECT item_id FROM outline.document WHERE workspace_id=:workspaceId
              AND connection_id=:connectionId AND id=:id AND deleted_at IS NULL FOR SHARE
            """)
    Optional<Long> selected(long workspaceId, long connectionId, long id);

    @NativeQuery("""
            SELECT item_id FROM outline.document WHERE workspace_id=:workspaceId
              AND connection_id=:connectionId AND id=ANY(CAST(:ids AS bigint[])) AND item_id IS NOT NULL
              ORDER BY item_id
            """)
    List<Long> itemIds(long workspaceId, long connectionId, Long[] ids);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE outline.document SET item_id=NULL WHERE workspace_id=:workspaceId
              AND connection_id=:connectionId AND id=ANY(CAST(:ids AS bigint[])) AND deleted_at IS NOT NULL
            """)
    void detachDeleted(long workspaceId, long connectionId, Long[] ids);

    @EntityGraph(attributePaths = "collaboratorSubjects")
    Optional<OutlineDocument> findByWorkspaceIdAndId(Long workspaceId, Long id);

    @EntityGraph(attributePaths = "collaboratorSubjects")
    List<OutlineDocument> findByWorkspaceId(Long workspaceId);

    /**
     * AI readers exclude the documents that a person with No AI created, edited or worked on. Mirror writes do not. The
     * choice counts at each address of the person's team. Without a team ID, it counts only at the linked address. The
     * caller asks {@code Outline} for the active connection first and passes it as
     * {@code source}. Without one, nothing may be read.
     */
    String PERSON_PROJECTION_GUARD = """
            AND d.connection_id=:#{#source.connectionId()}
            AND NOT EXISTS (SELECT 1 FROM person_view p
              WHERE p.refuses_ai AND p.outline_origin IS NOT NULL
                AND p.provider_team_id=:#{#source.providerTeamId()}
                AND (p.provider_team_id<>'' OR p.outline_origin=:#{#source.origin()})
                AND (p.provider_user_key=d.created_by_subject OR p.provider_user_key=d.updated_by_subject
                  OR EXISTS (SELECT 1 FROM outline.document_collaborator a
                    WHERE a.workspace_id=d.workspace_id AND a.connection_id=d.connection_id
                      AND a.document_id=d.id AND a.collaborator_subject=p.provider_user_key)))
        """;

    /** Stamp only the document versions that the same key actually listed. */
    @Query(value = """
            UPDATE outline.document d
            SET reader_registration=:#{#selection.registrationId()}, reader_generation=:#{#selection.generation()}, version=d.version+1
            FROM (SELECT x.id FROM outline.document x
                  JOIN unnest(CAST(:ids AS bigint[]),CAST(:versions AS bigint[])) seen(id,v)
                    ON (x.id,x.version)=(seen.id,seen.v)
                  WHERE x.workspace_id=:workspaceId AND x.connection_id=:connectionId
                    AND x.collection_id=:#{#selection.collectionId()} AND x.deleted_at IS NULL
                    AND x.published_at IS NOT NULL AND x.outline_revision IS NOT NULL
                  ORDER BY x.id FOR UPDATE OF x) held
            WHERE d.workspace_id=:workspaceId AND d.id=held.id RETURNING d.id
            """, nativeQuery = true)
    List<Long> confirmListed(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("selection") OutlineCollection.Selection selection,
            @Param("ids") Long[] ids,
            @Param("versions") Long[] versions);

    boolean existsByWorkspaceIdAndId(Long workspaceId, Long id);

    boolean existsByWorkspaceIdAndIdAndDeletedAtIsNull(Long workspaceId, Long id);

    boolean existsByWorkspaceIdAndIdAndDeletedAtIsNotNull(Long workspaceId, Long id);

    boolean existsByWorkspaceIdAndIdAndArchivedAtIsNotNull(Long workspaceId, Long id);

    @Transactional(propagation = Propagation.MANDATORY)
    long deleteByWorkspaceId(Long workspaceId);

    /** Live document counts by collection — one query for a whole connection. Each element is {@code [collectionId, count]}. */
    @Query(
            "SELECT d.collectionId, COUNT(d) FROM OutlineDocument d WHERE d.workspaceId = :workspaceId AND d.connectionId = :connectionId AND d.deletedAt IS NULL GROUP BY d.collectionId")
    List<Object[]> countLiveByCollection(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /** Locks one collection's mirrored rows, in id order, and returns their ids. */
    @Query(value = """
            SELECT id FROM outline.document
            WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND collection_id = :collectionId
            ORDER BY id
            FOR UPDATE
            """, nativeQuery = true)
    List<Long> lockIdsOfCollection(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("collectionId") String collectionId);

    /**
     * Tombstones one collection's live rows and returns their ids. It locks them in id order. It clears the same fields
     * as {@code OutlineMirrorRetentionService#clear}, and {@code version} moves, so an update that loaded a row before
     * fails instead of writing the text back. The caller changed the registration to deleted first, so no write adds a row
     * behind this one.
     */
    @Query(value = """
            UPDATE outline.document d
            SET deleted_at = now(), outline_revision = NULL, published_at = NULL, reader_registration = NULL,
                title = NULL, slug = NULL, collection_slug = NULL, parent_document_id = NULL,
                outline_created_at = NULL, archived_at = NULL, last_materialized_at = NULL,
                reader_generation = NULL, body_markdown = NULL, content_hash = NULL, created_by_subject = NULL,
                created_by_name = NULL, updated_by_subject = NULL, updated_by_name = NULL,
                updated_at = now(), version = d.version + 1
            FROM (SELECT id FROM outline.document
                  WHERE workspace_id = :workspaceId AND connection_id = :connectionId
                    AND collection_id = :collectionId AND deleted_at IS NULL
                  ORDER BY id FOR UPDATE) live
            WHERE d.workspace_id = :workspaceId AND d.id = live.id
            RETURNING d.id
            """, nativeQuery = true)
    List<Long> tombstoneCollection(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("collectionId") String collectionId);

    String DOCUMENT_USER = """
        FROM outline.document_user u JOIN public.identity link ON link.id=u.identity_id
        WHERE u.workspace_id=d.workspace_id AND u.connection_id=d.connection_id AND u.document_id=d.id
          AND u.revision=d.outline_revision AND u.checked_at > :#{#reader.since()} AND u.checked_at <= :#{#reader.now()}
          AND link.disabled_at IS NULL AND link.id IN (:#{#reader.links()})
          AND link.provider_user_key IN (:#{#reader.subjects()})
        """;

    String CURRENT_DOCUMENT = """
        AND d.connection_id=:#{#source.connectionId()}
        AND d.deleted_at IS NULL AND d.outline_revision IS NOT NULL AND d.published_at IS NOT NULL
        AND d.published_at <= :#{#reader.now()}
        AND EXISTS (SELECT 1 FROM outline.collection c
            WHERE c.workspace_id=d.workspace_id AND c.connection_id=d.connection_id
              AND c.collection_id=d.collection_id AND c.state='ENABLED'
              AND c.id=d.reader_registration AND c.proof_generation=d.reader_generation
              AND c.archived_at IS NULL
              AND c.readers_synced_at > :#{#reader.since()} AND c.readers_synced_at <= :#{#reader.now()}
              AND c.reader_lifecycle=:#{#reader.lifecycle()} AND c.reader_credential=:#{#reader.credential()})
        """;

    String SELECTED = CURRENT_DOCUMENT + " AND EXISTS (SELECT 1 " + DOCUMENT_USER + ") ";

    /** A direct document share discloses neither the collection name nor its members. */
    String COLLECTION = """
        ON place.workspace_id=d.workspace_id AND place.connection_id=d.connection_id AND place.id=d.reader_registration
          AND EXISTS (SELECT 1
        """ + DOCUMENT_USER + """
            AND ((place.permission IS NOT NULL AND NOT u.guest)
              OR (place.memberships_synced_at > :#{#reader.since()} AND place.memberships_synced_at <= :#{#reader.now()}
              AND (EXISTS (SELECT 1 FROM outline.collection_membership cm
                WHERE cm.workspace_id=place.workspace_id AND cm.connection_id=place.connection_id
                  AND cm.collection_id=place.id AND cm.identity_id=u.identity_id)
              OR EXISTS (SELECT 1 FROM outline.collection_group_membership cg
                JOIN outline.group_membership gm USING(workspace_id,connection_id,group_id)
                WHERE cg.workspace_id=place.workspace_id AND cg.connection_id=place.connection_id
                  AND cg.collection_id=place.id AND gm.identity_id=u.identity_id)))))
        """;

    record Observed(
            long itemId,
            long revision,
            @Nullable String editor,
            @Nullable String commentAuthor,
            @Nullable String parent,
            @Nullable String parentAuthor,
            @Nullable String body) {}

    @NativeQuery("""
            SELECT d.item_id,d.outline_revision,d.updated_by_subject,c.author_subject,c.parent_comment_id,p.author_subject,c.body
            FROM outline.document d
            JOIN outline.collection r ON r.workspace_id=d.workspace_id AND r.connection_id=d.connection_id
              AND r.id=d.reader_registration AND r.proof_generation=d.reader_generation
            LEFT JOIN outline.comment c ON c.workspace_id=d.workspace_id AND c.connection_id=d.connection_id
              AND c.document_id=d.id AND c.document_revision=d.outline_revision AND c.comment_id=:message
              AND c.reader_registration=d.reader_registration AND c.reader_generation=d.reader_generation
            LEFT JOIN outline.comment p ON p.workspace_id=d.workspace_id AND p.connection_id=d.connection_id
              AND p.document_id=d.id AND p.document_revision=d.outline_revision AND p.comment_id=c.parent_comment_id
              AND p.reader_registration=d.reader_registration AND p.reader_generation=d.reader_generation
            WHERE d.workspace_id=:workspaceId AND d.connection_id=:connectionId AND d.document_id=:document
              AND d.deleted_at IS NULL AND d.item_id IS NOT NULL AND d.outline_revision IS NOT NULL
              AND d.published_at IS NOT NULL AND r.state='ENABLED' AND r.archived_at IS NULL
            """)
    Optional<Observed> observed(long workspaceId, long connectionId, String document, String message);

    @NativeQuery("""
            SELECT d.document_id FROM outline.document d
            JOIN item_connection i ON i.workspace_id=d.workspace_id AND i.connection_id=d.connection_id AND i.item_id=d.item_id
            JOIN outline.collection c ON c.workspace_id=d.workspace_id AND c.connection_id=d.connection_id
                AND c.id=d.reader_registration AND c.proof_generation=d.reader_generation AND c.collection_id=d.collection_id
            WHERE d.workspace_id=:workspaceId AND d.connection_id=:connectionId AND i.server_id=:serverId
              AND i.source_tool='OUTLINE' AND d.item_id=:itemId AND d.deleted_at IS NULL AND d.published_at IS NOT NULL
              AND c.state='ENABLED' AND c.archived_at IS NULL
            """)
    Optional<String> selectedDocument(long workspaceId, long connectionId, long serverId, long itemId);

    @NativeQuery("""
            SELECT EXISTS (SELECT 1 FROM outline.document d
            WHERE d.workspace_id=:workspaceId AND d.connection_id=:connectionId AND d.document_id=:id
              AND d.collection_id=:collectionId AND d.outline_revision=:revision AND d.deleted_at IS NULL)
            """)
    boolean matchesCurrent(long workspaceId, long connectionId, String id, String collectionId, long revision);

    @NativeQuery("SELECT d.id FROM outline.document d WHERE d.workspace_id=:workspaceId AND d.id IN (:ids) " + SELECTED)
    List<Long> readableIds(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("ids") Collection<Long> ids);

    record DocumentAccess(
            String document,
            String collection,
            long revision,
            long version,
            String userId,
            long identityId,
            Instant checkedAt) {}

    @NativeQuery("""
        SELECT d.document_id,d.collection_id,d.outline_revision,d.version,access.provider_user_key,access.identity_id,access.checked_at
        FROM outline.document d CROSS JOIN LATERAL (
          SELECT link.provider_user_key,u.identity_id,u.checked_at
        """ + DOCUMENT_USER + """
          AND (:allowGuests OR NOT u.guest) ORDER BY link.id LIMIT 1
        ) access WHERE d.workspace_id=:workspaceId AND d.id=:id
        """ + SELECTED)
    Optional<DocumentAccess> documentAccess(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("id") long id,
            @Param("allowGuests") boolean allowGuests);

    /** Bound every parent step to the same selection. A parent has to pass the same reader and writer checks. */
    @NativeQuery("""
            WITH RECURSIVE selected AS NOT MATERIALIZED (
                SELECT d.id,d.connection_id,d.document_id AS native_id,d.parent_document_id AS parent,d.title,d.slug,
                    d.outline_updated_at AS updated,d.archived_at AS archived,d.outline_revision AS revision,
                    d.published_at AS published,d.reader_registration AS registration,
                    d.reader_generation AS generation,place.name AS collection,place.id AS visible_collection
                FROM outline.document d LEFT JOIN outline.collection place
            """ + COLLECTION + """
                WHERE d.workspace_id=:workspaceId
            """ + SELECTED + """
            ), ancestors AS (
                SELECT s.*,0 AS depth FROM selected s WHERE s.id IN (:ids)
                UNION ALL
                SELECT p.*,a.depth+1 FROM ancestors a JOIN selected p
                  ON p.connection_id=a.connection_id AND p.native_id=a.parent
                    AND p.registration=a.registration AND p.generation=a.generation
                WHERE a.depth < 8
            )
            SELECT DISTINCT id,native_id AS "nativeId",parent,title,slug,updated,archived,revision,
                    published,registration,generation,collection,visible_collection AS "visibleCollection" FROM ancestors
            """)
    List<Reference> references(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("ids") Collection<Long> ids);

    interface Reference {
        long getId();

        String getNativeId();

        @Nullable
        String getParent();

        @Nullable
        String getTitle();

        @Nullable
        String getSlug();

        @Nullable
        Instant getUpdated();

        @Nullable
        Instant getArchived();

        long getRevision();

        Instant getPublished();

        long getRegistration();

        long getGeneration();

        @Nullable
        String getCollection();

        @Nullable
        Long getVisibleCollection();
    }

    @NativeQuery("SELECT d.* FROM outline.document d WHERE d.workspace_id=:workspaceId AND d.id=:id " + SELECTED)
    Optional<OutlineDocument> forReader(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("id") long id);

    @NativeQuery("SELECT d.* FROM outline.document d WHERE d.workspace_id=:workspaceId " + SELECTED
            + "ORDER BY d.outline_updated_at DESC NULLS LAST, d.id ASC")
    List<OutlineDocument> recentForReader(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            Pageable pageable);

    /** Locks the connection's mirrored rows, in id order, and returns their ids. */
    @Query(
            value =
                    "SELECT id FROM outline.document WHERE workspace_id = :workspaceId AND connection_id=:connectionId ORDER BY id FOR UPDATE",
            nativeQuery = true)
    List<Long> lockIdsOfConnection(long workspaceId, long connectionId);

    @NativeQuery("SELECT id FROM outline.document WHERE workspace_id=:workspaceId AND connection_id=:connectionId")
    List<Long> idsOnConnection(long workspaceId, long connectionId);

    @NativeQuery(
            "SELECT id FROM outline.document WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND id=ANY(CAST(:ids AS bigint[]))")
    List<Long> idsOnConnection(long workspaceId, long connectionId, Long[] ids);

    /**
     * Hard-deletes these mirrored rows: an erasure removes the bodies, it does not tombstone them. It must not clear
     * the persistence context, because a workspace purge goes on to change the workspace it loaded.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query(
            value =
                    "DELETE FROM outline.document WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS bigint[]))",
            nativeQuery = true)
    int deleteByIds(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids);

    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot(d.id, d.documentId, d.collectionId, d.collectionSlug, d.parentDocumentId, d.title, d.slug, d.archivedAt, d.outlineUpdatedAt, d.contentHash, d.deletedAt, LENGTH(d.bodyMarkdown), d.version, d.createdBySubject, d.outlineRevision, d.publishedAt) FROM OutlineDocument d WHERE d.workspaceId = :workspaceId AND d.connectionId = :connectionId AND d.id = :id AND d.archivedAt IS NOT NULL AND d.deletedAt IS NULL")
    Optional<OutlineDocumentSnapshot> archivedVersion(long workspaceId, long id, long connectionId);

    /** One mirrored document by its Outline id — the row a write transaction re-reads before mutating it. */
    @EntityGraph(attributePaths = "collaboratorSubjects")
    Optional<OutlineDocument> findByWorkspaceIdAndConnectionIdAndDocumentId(
            Long workspaceId, Long connectionId, String documentId);

    /**
     * The body-free diff set the reconcile runs against. {@code LENGTH(body_markdown)} is evaluated in Postgres,
     * so no Markdown body crosses the wire or lands on the heap.
     */
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot(d.id, d.documentId, d.collectionId, d.collectionSlug, d.parentDocumentId, d.title, d.slug, d.archivedAt, d.outlineUpdatedAt, d.contentHash, d.deletedAt, LENGTH(d.bodyMarkdown), d.version, d.createdBySubject, d.outlineRevision, d.publishedAt) FROM OutlineDocument d WHERE d.workspaceId = :workspaceId AND d.connectionId = :connectionId")
    List<OutlineDocumentSnapshot> findSnapshotsByWorkspaceIdAndConnectionId(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot(d.id, d.documentId, d.collectionId, d.collectionSlug, d.parentDocumentId, d.title, d.slug, d.archivedAt, d.outlineUpdatedAt, d.contentHash, d.deletedAt, LENGTH(d.bodyMarkdown), d.version, d.createdBySubject, d.outlineRevision, d.publishedAt) FROM OutlineDocument d WHERE d.workspaceId = :workspaceId AND d.connectionId = :connectionId AND d.id = :id AND d.archivedAt IS NOT NULL AND d.deletedAt IS NULL")
    Optional<OutlineDocumentSnapshot> archivedVersion(long workspaceId, long id, long connectionId);

    /** One mirrored document's snapshot — the webhook targeted-refresh routing lookup (no body loaded). */
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot(d.id, d.documentId, d.collectionId, d.collectionSlug, d.parentDocumentId, d.title, d.slug, d.archivedAt, d.outlineUpdatedAt, d.contentHash, d.deletedAt, LENGTH(d.bodyMarkdown), d.version, d.createdBySubject, d.outlineRevision, d.publishedAt) FROM OutlineDocument d WHERE d.workspaceId = :workspaceId AND d.connectionId = :connectionId AND d.documentId = :documentId")
    Optional<OutlineDocumentSnapshot> findSnapshotByDocumentId(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("documentId") String documentId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot(
                d.id,d.documentId,d.collectionId,d.collectionSlug,d.parentDocumentId,d.title,d.slug,d.archivedAt,
                d.outlineUpdatedAt,d.contentHash,d.deletedAt,LENGTH(d.bodyMarkdown),d.version,d.createdBySubject,
                d.outlineRevision,d.publishedAt)
            FROM OutlineDocument d WHERE d.workspaceId=:workspaceId AND d.connectionId=:connectionId AND d.id=:id
            """)
    Optional<OutlineDocumentSnapshot> snapshot(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId, @Param("id") long id);

    /** A bounded page of the workspace's mirrored documents: live rows first, most-recently-updated first within each group. */
    @NativeQuery("SELECT d.* FROM outline.document d WHERE d.workspace_id = :workspaceId "
            + PERSON_PROJECTION_GUARD
            + "ORDER BY d.deleted_at ASC NULLS FIRST, d.outline_updated_at DESC NULLS LAST, d.id ASC")
    List<OutlineDocument> findForProjection(
            @Param("workspaceId") long workspaceId, @Param("source") Server source, Pageable pageable);

    @NativeQuery("SELECT d.* FROM outline.document d WHERE d.workspace_id=:workspaceId AND d.id=:documentId "
            + PERSON_PROJECTION_GUARD)
    Optional<OutlineDocument> findByWorkspaceIdAndIdForProjection(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("documentId") long documentId);

    String AUTHORSHIP = """
        SELECT d.workspace_id,d.id,d.connection_id,d.created_by_subject,d.updated_by_subject,
            ARRAY(SELECT a.collaborator_subject::text FROM outline.document_collaborator a
                WHERE a.workspace_id=d.workspace_id AND a.connection_id=d.connection_id AND a.document_id=d.id
                ORDER BY a.id),d.deleted_at
        FROM outline.document d WHERE d.workspace_id=:workspaceId
        """;

    @NativeQuery(AUTHORSHIP + " AND d.id=:documentId")
    Optional<OutlineDocumentAccess> findAccess(
            @Param("workspaceId") long workspaceId, @Param("documentId") long documentId);

    @NativeQuery(AUTHORSHIP + " AND d.connection_id=:connectionId AND d.id IN (:ids) AND d.deleted_at IS NULL")
    List<OutlineDocumentAccess> writers(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("ids") Collection<Long> ids);

    /**
     * The character bound the searchable tsvector is built over. Postgres refuses a tsvector over 1 MB and
     * {@code body_markdown} is unbounded, so without this truncation one oversized document makes the query ERROR
     * and permanently breaks retrieval for the whole workspace.
     *
     * <p>Documentation only — the value is inlined in {@link #searchByRelevance}'s SQL, which must stay
     * byte-for-byte equivalent to the {@code ix_outline_document_fts} index expression or the index is silently
     * dropped.
     */
    int FTS_BODY_CHAR_LIMIT = 900_000;

    /**
     * Live documents ranked by full-text relevance to {@code query} (websearch syntax) — the retrieval path
     * behind {@code OutlineDocumentSelector}. The {@code simple} FTS config keeps matching language-neutral
     * (no stemming, no stopword list) for mixed-language wikis. Rows without a body are excluded:
     * there is no body to rank against.
     *
     * <p>The {@code to_tsvector(...)} expression is repeated verbatim in the WHERE clause, in {@code ts_rank},
     * and in the {@code ix_outline_document_fts} GIN index — all three must match exactly or Postgres falls
     * back to rebuilding a tsvector per row per call. See {@link #FTS_BODY_CHAR_LIMIT} for why the
     * {@code left(...)} bound is a correctness guard and not an optimisation.
     */
    String RANKED =
            "AND deleted_at IS NULL AND body_markdown IS NOT NULL AND to_tsvector('simple', coalesce(title, '') || ' ' || left(coalesce(body_markdown, ''), 900000)) @@ websearch_to_tsquery('simple', :query) ORDER BY ts_rank(to_tsvector('simple', coalesce(title, '') || ' ' || left(coalesce(body_markdown, ''), 900000)), websearch_to_tsquery('simple', :query)) DESC, outline_updated_at DESC NULLS LAST, id ASC LIMIT :limit";

    @NativeQuery("SELECT d.* FROM outline.document d WHERE d.workspace_id = :workspaceId " + SELECTED + RANKED)
    List<OutlineDocument> searchForReader(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("query") String query,
            @Param("limit") int limit);

    @NativeQuery("SELECT d.* FROM outline.document d WHERE d.workspace_id = :workspaceId " + PERSON_PROJECTION_GUARD
            + RANKED)
    List<OutlineDocument> searchByRelevance(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("query") String query,
            @Param("limit") int limit);

    /**
     * Staleness drop: delete every tombstoned row whose {@code deleted_at} is older than {@code cutoff} for
     * one workspace — the hard ceiling on how long a vanished document lingers as a marker. Idempotent.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    long deleteByWorkspaceIdAndDeletedAtBefore(Long workspaceId, Instant cutoff);

    /**
     * The few columns it takes to name a mirrored document on a read surface that has only its id. The
     * collection is named as Outline shows it, never by its url id, which is a random slug nobody reads;
     * a collection whose name was never captured leaves it null.
     */
    @Query(
            "SELECT d.id AS id, d.connectionId AS connectionId, d.title AS title, col.name AS collectionName FROM OutlineDocument d LEFT JOIN OutlineCollection col ON col.workspaceId = d.workspaceId AND col.connectionId = d.connectionId AND col.collectionId = d.collectionId WHERE d.workspaceId = :workspaceId AND d.id IN (:ids)")
    List<DocumentLabel> findLabels(@Param("workspaceId") long workspaceId, @Param("ids") Collection<Long> ids);

    interface DocumentLabel {
        long getConnectionId();

        Long getId();

        @Nullable
        String getTitle();

        @Nullable
        String getCollectionName();
    }

    /** The documents of one connection that this person created, edited or worked on. */
    @Query(value = """
        SELECT d.id FROM outline.document d
        WHERE d.workspace_id=:workspaceId AND d.connection_id=:connectionId
          AND (:subject IN (d.created_by_subject,d.updated_by_subject) OR EXISTS (SELECT 1 FROM outline.document_collaborator a
                WHERE a.workspace_id=d.workspace_id AND a.connection_id=d.connection_id
                  AND a.document_id=d.id AND a.collaborator_subject=:subject))
        """, nativeQuery = true)
    List<Long> findIdsOfPerson(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("subject") String subject);
}
