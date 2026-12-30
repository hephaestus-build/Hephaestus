package de.tum.cit.aet.hephaestus.work.outline.domain;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentAccess;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineReaders.Reader;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repository for the mirrored {@link OutlineDocument} rows — the only place the agent read path resolves
 * Outline content from; nothing here reaches the Outline API. Every finder carries the {@code workspace_id}
 * predicate the tenancy {@code StatementInspector} requires.
 */
public interface OutlineDocumentRepository extends JpaRepository<OutlineDocument, Long> {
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
                  OR jsonb_exists(d.collaborator_subjects,p.provider_user_key)))
        """;

    /** Stamp only the document versions that the same key actually listed. */
    @Query(value = """
            UPDATE outline_document d
            SET reader_registration=:#{#selection.registrationId()}, reader_generation=:#{#selection.generation()}, version=d.version+1
            FROM (SELECT x.id FROM outline_document x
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

    long deleteByWorkspaceId(Long workspaceId);

    /** One collection's live (non-tombstoned) document count — the single-row admin DTO figure. */
    long countByWorkspaceIdAndConnectionIdAndCollectionIdAndDeletedAtIsNull(
            Long workspaceId, Long connectionId, String collectionId);

    /** Live document counts by collection — one query for the whole admin list. Each element is {@code [collectionId, count]}. */
    @Query(
            "SELECT d.collectionId, COUNT(d) FROM OutlineDocument d WHERE d.workspaceId = :workspaceId AND d.connectionId = :connectionId AND d.deletedAt IS NULL GROUP BY d.collectionId")
    List<Object[]> countLiveByCollection(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /** Locks one collection's mirrored rows, in id order, and returns their ids. */
    @Query(value = """
            SELECT id FROM outline_document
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
            UPDATE outline_document d
            SET deleted_at = now(), outline_revision = NULL, published_at = NULL, reader_registration = NULL,
                reader_generation = NULL, body_markdown = NULL, content_hash = NULL, created_by_subject = NULL,
                created_by_name = NULL, updated_by_subject = NULL, updated_by_name = NULL,
                collaborator_subjects = NULL, updated_at = now(), version = d.version + 1
            FROM (SELECT id FROM outline_document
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

    String SELECTED = """
            AND d.connection_id=:#{#source.connectionId()}
            AND d.deleted_at IS NULL AND d.outline_revision IS NOT NULL AND d.published_at IS NOT NULL
            AND EXISTS (SELECT 1 FROM outline_collection c
                WHERE c.workspace_id=d.workspace_id AND c.connection_id=d.connection_id
                  AND c.collection_id=d.collection_id AND c.state='ENABLED'
                  AND c.id=d.reader_registration AND c.proof_generation=d.reader_generation
                  AND c.visibility_class='PROVIDER_TEAM' AND c.proof_state='PROVEN'
                  AND c.readers_synced_at > :#{#reader.since()} AND c.readers_synced_at <= :#{#reader.now()}
                  AND c.reader_lifecycle=:#{#reader.lifecycle()} AND c.reader_credential=:#{#reader.credential()}
                  AND c.reader_subject IN (:#{#reader.subjects()}))
            """;

    @NativeQuery("SELECT d.id FROM outline_document d WHERE d.workspace_id=:workspaceId AND d.id IN (:ids) " + SELECTED)
    List<Long> readableIds(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("ids") Collection<Long> ids);

    record Relative(long id, boolean parent, long rootVersion, long version) {}

    /** Only structural candidates. The reader must admit both endpoints before returning a link. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository$Relative(
                d.id, CASE WHEN d.documentId=r.parentDocumentId THEN true ELSE false END, r.version, d.version)
            FROM OutlineDocument r JOIN OutlineDocument d
              ON d.workspaceId=r.workspaceId AND d.connectionId=r.connectionId AND d.id<>r.id
             AND d.collectionId=r.collectionId AND d.readerRegistration=r.readerRegistration
             AND d.readerGeneration=r.readerGeneration
             AND (d.documentId=r.parentDocumentId OR d.parentDocumentId=r.documentId)
            WHERE r.workspaceId=:workspaceId AND r.connectionId=:connectionId AND r.id=:rootId
              AND r.outlineRevision=:revision AND r.deletedAt IS NULL AND d.deletedAt IS NULL
            ORDER BY CASE WHEN d.documentId=r.parentDocumentId THEN 0 ELSE 1 END,d.id
            """)
    List<Relative> relatives(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("rootId") long rootId,
            @Param("revision") long revision,
            Pageable page);

    /** Bound every parent step to the same selection. A parent has to pass the same reader and writer checks. */
    @NativeQuery("""
            WITH RECURSIVE selected AS NOT MATERIALIZED (
                SELECT d.id,d.connection_id,d.document_id AS native_id,d.parent_document_id AS parent,d.title,d.slug,
                    d.outline_updated_at AS updated,d.archived_at AS archived,d.outline_revision AS revision,
                    d.published_at AS published,d.reader_registration AS registration,
                    d.reader_generation AS generation,place.name AS collection
                FROM outline_document d JOIN outline_collection place
                  ON place.workspace_id=d.workspace_id AND place.id=d.reader_registration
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
                    published,registration,generation,collection FROM ancestors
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
    }

    @NativeQuery("SELECT d.* FROM outline_document d WHERE d.workspace_id=:workspaceId AND d.id=:id " + SELECTED)
    Optional<OutlineDocument> forReader(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("id") long id);

    @NativeQuery("SELECT d.* FROM outline_document d WHERE d.workspace_id=:workspaceId " + SELECTED
            + "ORDER BY d.outline_updated_at DESC NULLS LAST, d.id ASC")
    List<OutlineDocument> recentForReader(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            Pageable pageable);

    /** Locks the connection's mirrored rows, in id order, and returns their ids. */
    @Query(
            value =
                    "SELECT id FROM outline_document WHERE workspace_id = :workspaceId AND connection_id=:connectionId ORDER BY id FOR UPDATE",
            nativeQuery = true)
    List<Long> lockIdsOfConnection(long workspaceId, long connectionId);

    @NativeQuery("SELECT id FROM outline_document WHERE workspace_id=:workspaceId AND connection_id=:connectionId")
    List<Long> idsOnConnection(long workspaceId, long connectionId);

    @NativeQuery(
            "SELECT id FROM outline_document WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND id=ANY(CAST(:ids AS bigint[]))")
    List<Long> idsOnConnection(long workspaceId, long connectionId, Long[] ids);

    /**
     * Hard-deletes these mirrored rows: an erasure removes the bodies, it does not tombstone them. It must not clear
     * the persistence context, because a workspace purge goes on to change the workspace it loaded.
     */
    @Modifying(flushAutomatically = true)
    @Query(
            value =
                    "DELETE FROM outline_document WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS bigint[]))",
            nativeQuery = true)
    int deleteByIds(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids);

    /** One mirrored document by its Outline id — the row a write transaction re-reads before mutating it. */
    Optional<OutlineDocument> findByWorkspaceIdAndConnectionIdAndDocumentId(
            Long workspaceId, Long connectionId, String documentId);

    /**
     * The body-free diff set the reconcile runs against. {@code LENGTH(body_markdown)} is evaluated in Postgres,
     * so no Markdown body crosses the wire or lands on the heap.
     */
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot(d.id, d.documentId, d.collectionId, d.collectionSlug, d.parentDocumentId, d.title, d.slug, d.archivedAt, d.outlineUpdatedAt, d.contentHash, d.deletedAt, LENGTH(d.bodyMarkdown), d.version, d.createdBySubject, d.outlineRevision, d.publishedAt) FROM OutlineDocument d WHERE d.workspaceId = :workspaceId AND d.connectionId = :connectionId")
    List<OutlineDocumentSnapshot> findSnapshotsByWorkspaceIdAndConnectionId(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /** One mirrored document's snapshot — the webhook targeted-refresh routing lookup (no body loaded). */
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot(d.id, d.documentId, d.collectionId, d.collectionSlug, d.parentDocumentId, d.title, d.slug, d.archivedAt, d.outlineUpdatedAt, d.contentHash, d.deletedAt, LENGTH(d.bodyMarkdown), d.version, d.createdBySubject, d.outlineRevision, d.publishedAt) FROM OutlineDocument d WHERE d.workspaceId = :workspaceId AND d.connectionId = :connectionId AND d.documentId = :documentId")
    Optional<OutlineDocumentSnapshot> findSnapshotByDocumentId(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("documentId") String documentId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot(
                d.id,d.documentId,d.collectionId,d.collectionSlug,d.parentDocumentId,d.title,d.slug,d.archivedAt,
                d.outlineUpdatedAt,d.contentHash,d.deletedAt,LENGTH(d.bodyMarkdown),d.version,d.createdBySubject,
                d.outlineRevision,d.publishedAt)
            FROM OutlineDocument d WHERE d.workspaceId=:workspaceId AND d.connectionId=:connectionId AND d.id=:id
            """)
    Optional<OutlineDocumentSnapshot> snapshot(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId, @Param("id") long id);

    /** A bounded page of the workspace's mirrored documents: live rows first, most-recently-updated first within each group. */
    @NativeQuery("SELECT d.* FROM outline_document d WHERE d.workspace_id = :workspaceId "
            + PERSON_PROJECTION_GUARD
            + "ORDER BY d.deleted_at ASC NULLS FIRST, d.outline_updated_at DESC NULLS LAST, d.id ASC")
    List<OutlineDocument> findForProjection(
            @Param("workspaceId") long workspaceId, @Param("source") Server source, Pageable pageable);

    @NativeQuery("SELECT d.* FROM outline_document d WHERE d.workspace_id=:workspaceId AND d.id=:documentId "
            + PERSON_PROJECTION_GUARD)
    Optional<OutlineDocument> findByWorkspaceIdAndIdForProjection(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("documentId") long documentId);

    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentAccess(d.workspaceId,d.id,d.connectionId,d.createdBySubject,d.updatedBySubject,d.collaboratorSubjects,d.deletedAt) FROM OutlineDocument d WHERE d.workspaceId=:workspaceId AND d.id=:documentId")
    Optional<OutlineDocumentAccess> findAccess(
            @Param("workspaceId") long workspaceId, @Param("documentId") long documentId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentAccess(
                d.workspaceId,d.id,d.connectionId,d.createdBySubject,d.updatedBySubject,d.collaboratorSubjects,d.deletedAt)
            FROM OutlineDocument d WHERE d.workspaceId=:workspaceId AND d.connectionId=:connectionId
                AND d.id IN (:ids) AND d.deletedAt IS NULL
            """)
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
     * (no stemming, no stopword list) for mixed-language wikis. Tombstoned and body-evicted rows are excluded:
     * there is no body to rank against.
     *
     * <p>The {@code to_tsvector(...)} expression is repeated verbatim in the WHERE clause, in {@code ts_rank},
     * and in the {@code ix_outline_document_fts} GIN index — all three must match exactly or Postgres falls
     * back to rebuilding a tsvector per row per call. See {@link #FTS_BODY_CHAR_LIMIT} for why the
     * {@code left(...)} bound is a correctness guard and not an optimisation.
     */
    String RANKED =
            "AND deleted_at IS NULL AND body_markdown IS NOT NULL AND to_tsvector('simple', coalesce(title, '') || ' ' || left(coalesce(body_markdown, ''), 900000)) @@ websearch_to_tsquery('simple', :query) ORDER BY ts_rank(to_tsvector('simple', coalesce(title, '') || ' ' || left(coalesce(body_markdown, ''), 900000)), websearch_to_tsquery('simple', :query)) DESC, outline_updated_at DESC NULLS LAST, id ASC LIMIT :limit";

    @NativeQuery("SELECT d.* FROM outline_document d WHERE d.workspace_id = :workspaceId " + SELECTED + RANKED)
    List<OutlineDocument> searchForReader(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("query") String query,
            @Param("limit") int limit);

    @NativeQuery("SELECT d.* FROM outline_document d WHERE d.workspace_id = :workspaceId " + PERSON_PROJECTION_GUARD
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
    long deleteByWorkspaceIdAndDeletedAtBefore(Long workspaceId, Instant cutoff);

    String BODY_BYTES = "octet_length(body_markdown) + coalesce(octet_length(outline_comments::text),0) "
            + "+ coalesce(octet_length(outline_revisions::text),0)";

    /**
     * Total size (in bytes) of the workspace's mirrored Markdown bodies — the figure the size cap is
     * enforced against. {@code octet_length} counts UTF-8 bytes, not characters, so the cap holds exactly
     * for multibyte content instead of under-counting it. Native for the {@code SUM(octet_length(...))}
     * aggregate; coalesces an all-null/empty workspace to 0.
     */
    @Query(
            value = "SELECT COALESCE(SUM(" + BODY_BYTES
                    + "), 0) FROM outline_document WHERE workspace_id = :workspaceId",
            nativeQuery = true)
    long sumBodySizeByWorkspaceId(@Param("workspaceId") long workspaceId);

    /**
     * Eviction candidates: {@code [id, body byte size]} for the {@code limit} rows that still hold a body and
     * were exported longest ago (a never-exported row evicts before a recently-refreshed one). The byte size
     * ({@code octet_length}) matches the unit {@link #sumBodySizeByWorkspaceId} enforces the cap in, so the
     * caller's running subtraction stays byte-accurate. The service walks this page, nulling bodies until the
     * workspace is back under the cap, and re-queries for the next page if it is not — an evicted row drops
     * out of this result set, so the pages advance on their own.
     *
     * <p>The {@code LIMIT} is a correctness bound, not a page size: {@link #evictBodies} binds one parameter
     * per id, and Postgres caps a statement at 65 535 bind parameters (the planner degrades long before that),
     * so an unbounded candidate list over a large over-cap mirror would exceed it. Native for the
     * {@code octet_length(...)} projection.
     */
    @Query(
            value =
                    "SELECT id, " + BODY_BYTES
                            + " FROM outline_document WHERE workspace_id = :workspaceId AND body_markdown IS NOT NULL ORDER BY last_materialized_at ASC NULLS FIRST, id ASC LIMIT :limit",
            nativeQuery = true)
    List<Object[]> findEvictionCandidates(@Param("workspaceId") long workspaceId, @Param("limit") int limit);

    /**
     * Frees mirrored bodies for the size cap: null {@code body_markdown} and stamp
     * {@code body_evicted_at} for the given rows, which it locks in id order.
     * {@code content_hash} is deliberately KEPT so the unchanged-check still holds — an evicted-but-unmodified document is not re-exported (and
     * re-evicted) on every pass; the body comes back only when upstream changes or a targeted refresh
     * asks for it. {@code version} moves, because another writer shares the connection with this one: an update that
     * loaded the row before fails instead of writing the body back. Returns rows affected.
     *
     * <p>Callers must chunk {@code ids} (the retention service does, at
     * {@code OutlineMirrorRetentionService#EVICTION_BATCH_SIZE}): every id is one bind parameter in the
     * {@code IN} list.
     */
    @Modifying
    @Transactional
    @Query(value = """
            UPDATE outline_document d
            SET body_markdown = NULL, outline_comments = NULL, outline_revisions = NULL, body_evicted_at = now(), version = d.version + 1
            FROM (SELECT id FROM outline_document
                  WHERE workspace_id = :workspaceId AND id IN (:ids)
                  ORDER BY id FOR UPDATE) held
            WHERE d.workspace_id = :workspaceId AND d.id = held.id
            """, nativeQuery = true)
    int evictBodies(@Param("workspaceId") long workspaceId, @Param("ids") List<Long> ids);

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
        SELECT d.id FROM outline_document d
        WHERE d.workspace_id=:workspaceId AND d.connection_id=:connectionId
          AND (:subject IN (d.created_by_subject,d.updated_by_subject) OR jsonb_exists(d.collaborator_subjects,:subject))
        """, nativeQuery = true)
    List<Long> findIdsOfPerson(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("subject") String subject);
}
