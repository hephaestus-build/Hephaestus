package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Server;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders.Reader;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface OutlineWorkRepository extends Repository<OutlineDocument, Long> {
    String IMPORTED = """
        FROM outline.document d JOIN item i ON i.workspace_id=d.workspace_id
          AND i.id=d.item_id AND i.source_tool='OUTLINE' AND i.kind='outline.document'
          AND i.removed_at IS NULL
        """;

    String VISIBLE =
            """
        WHERE d.workspace_id=:workspaceId
        """ + OutlineDocumentRepository.CURRENT_DOCUMENT + """
        AND (i.id=:#{#reader.sharedItem()} OR EXISTS (SELECT 1
        """ + OutlineDocumentRepository.DOCUMENT_USER + ")) ";

    String SELECTED = VISIBLE + " AND (:item=0 OR i.id=:item) ";

    String WRITERS = """
        SELECT d.connection_id, d.created_by_subject AS subject
        UNION ALL SELECT d.connection_id, d.updated_by_subject
        UNION ALL SELECT w.connection_id,w.collaborator_subject FROM outline.document_collaborator w
            WHERE w.workspace_id=d.workspace_id AND w.connection_id=d.connection_id AND w.document_id=d.id
        """;

    String REVISIONS = """
        FROM outline.revision e
        WHERE e.workspace_id=d.workspace_id AND e.connection_id=d.connection_id AND e.document_id=d.id
          AND e.reader_registration=d.reader_registration
          AND e.reader_generation=d.reader_generation
          AND e.document_revision=d.outline_revision
          AND e.author_subject IS NOT NULL
        """;

    String CURRENT_COMMENT = """
          AND e.reader_registration=d.reader_registration
          AND e.reader_generation=d.reader_generation
          AND e.document_revision=d.outline_revision
          AND btrim(e.author_subject)<>'' AND e.body IS NOT NULL
          AND e.created_at<=e.updated_at
          AND e.updated_at<=:#{#reader.now()}
        """;

    /** A published document of an enabled collection whose list of readers is withdrawn and not yet proven again. */
    @NativeQuery("SELECT EXISTS (SELECT 1 " + IMPORTED + """
          JOIN outline.collection c ON c.workspace_id=d.workspace_id AND c.connection_id=d.connection_id
            AND c.collection_id=d.collection_id
        WHERE d.workspace_id=:workspaceId AND d.connection_id=:connectionId AND i.id=:item
          AND d.deleted_at IS NULL AND d.published_at IS NOT NULL
          AND c.state='ENABLED' AND c.archived_at IS NULL
          AND (c.readers_synced_at IS NULL OR c.id IS DISTINCT FROM d.reader_registration
            OR c.proof_generation IS DISTINCT FROM d.reader_generation))
        """)
    boolean confirmsReaders(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId, @Param("item") long item);

    /** Ask for the writers once. The second read refuses any new subject until it too has permission. */
    @NativeQuery("SELECT DISTINCT w.subject " + IMPORTED + " CROSS JOIN LATERAL ( " + WRITERS
            + " UNION ALL SELECT d.connection_id, e.author_subject " + REVISIONS + ") w " + SELECTED
            + " AND btrim(w.subject)<>''")
    List<String> subjects(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("item") long item);

    record Occurrence(
            long itemId,
            long documentId,
            long version,
            long registration,
            long revision,
            Instant published,
            @Nullable String creator,
            @Nullable String creatorName,
            Instant occurred,
            String kind,
            @Nullable String actor,
            @Nullable String actorName,
            String eventId) {}

    record Window(
            @Nullable Instant startAt,
            @Nullable Instant endAt,
            boolean own,
            @Nullable Instant beforeAt,
            long beforeId,
            int pageSize,
            List<String> teamSubjects) {
        public boolean grouped() {
            return !teamSubjects.isEmpty();
        }

        public String[] selected() {
            return teamSubjects.toArray(String[]::new);
        }
    }

    String PERMITTED = """
          AND NOT EXISTS (SELECT 1 FROM (
        """ + WRITERS + """
          ) w WHERE w.connection_id=d.connection_id AND btrim(w.subject)<>''
            AND NOT w.subject=ANY(CAST(:allowed AS text[])))
        """;

    record Selection(Optional<Set<String>> items) {
        public boolean restricted() {
            return items.isPresent();
        }

        public String[] ids() {
            return items.orElse(Set.of()).toArray(String[]::new);
        }
    }

    record Hit(long item, long revision) {}

    String SCOPE = VISIBLE + """
        AND (NOT :#{#selection.restricted()} OR CAST(i.id AS text)=ANY(CAST(:#{#selection.ids()} AS text[])))
        """;
    String TERMS = """
        AND i.id IN (
          SELECT public.matching_items(:workspaceId, :#{#source.connectionId()}, :filter)
          UNION ALL
          SELECT d.item_id FROM outline.document d JOIN outline.collection place
        """ + OutlineDocumentRepository.COLLECTION + """
          WHERE d.workspace_id=:workspaceId AND d.connection_id=:#{#source.connectionId()}
            AND d.deleted_at IS NULL AND strpos(lower(place.name),lower(:filter))>0)
        """;
    String HITS = "SELECT DISTINCT i.id,d.outline_revision " + IMPORTED + SCOPE + PERMITTED;
    String PAGE = " ORDER BY i.id LIMIT :size OFFSET :start ";

    @NativeQuery("SELECT DISTINCT w.subject " + IMPORTED + " CROSS JOIN LATERAL ( " + WRITERS + ") w " + SCOPE + TERMS
            + " AND btrim(w.subject)<>''")
    List<String> matchingWriters(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("selection") Selection selection,
            @Param("filter") String filter);

    @NativeQuery(HITS + TERMS + PAGE)
    List<Hit> search(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("selection") Selection selection,
            @Param("allowed") String[] allowed,
            @Param("filter") String filter,
            @Param("start") int start,
            @Param("size") int size);

    @NativeQuery(HITS + PAGE)
    List<Hit> browse(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("selection") Selection selection,
            @Param("allowed") String[] allowed,
            @Param("start") int start,
            @Param("size") int size);

    @NativeQuery("SELECT count(DISTINCT i.id) " + IMPORTED + SCOPE + PERMITTED)
    long countVisible(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("selection") Selection selection,
            @Param("allowed") String[] allowed);

    record Entry(
            long item,
            long id,
            long revision,
            @Nullable String title,
            @Nullable String slug,
            @Nullable String collection) {}

    @NativeQuery("SELECT i.id AS item,d.id,d.outline_revision,d.title,d.slug,place.name " + IMPORTED
            + " LEFT JOIN outline.collection place " + OutlineDocumentRepository.COLLECTION
            + SELECTED + PERMITTED + """
              AND (CAST(:slug AS text) IS NULL OR d.slug=:slug)
            ORDER BY i.id
            """)
    List<Entry> entries(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("item") long item,
            @Param("allowed") String[] allowed,
            @Param("slug") @Nullable String slug);

    /** A publication belongs to the document author. Outline does not identify who clicked Publish. */
    @NativeQuery("""
        WITH events AS (
          SELECT i.id AS item_id,d.id AS document_id,d.version,d.reader_registration,d.outline_revision,d.published_at,
                 d.created_by_subject,d.created_by_name,f.occurred,f.kind,f.actor,
                 CASE WHEN f.actor=d.created_by_subject THEN d.created_by_name
                      WHEN f.actor=d.updated_by_subject THEN d.updated_by_name END AS actor_name,f.event_id
        """ + IMPORTED + """
          CROSS JOIN LATERAL (
            SELECT d.published_at AS occurred,'PUBLISHED' AS kind,NULL::text AS actor,'' AS event_id
            UNION ALL
            SELECT e.created_at,'REVISED',e.author_subject,e.revision_id
        """ + REVISIONS + """
              AND e.author_subject=ANY(CAST(:allowed AS text[]))
          ) f
        """ + SELECTED + PERMITTED + """
          AND f.occurred<=:#{#reader.now()}
          AND f.occurred>=COALESCE(CAST(:#{#window.startAt()} AS timestamptz),'-infinity')
          AND f.occurred<COALESCE(CAST(:#{#window.endAt()} AS timestamptz),'infinity')
          AND (NOT :#{#window.grouped()} OR COALESCE(f.actor,d.created_by_subject)=ANY(CAST(:#{#window.selected()} AS text[])))
          AND (NOT :#{#window.own()} OR COALESCE(f.actor,d.created_by_subject) IN (:#{#reader.subjects()}))
        ), page AS (
          SELECT item_id,max(occurred) AS latest FROM events GROUP BY item_id
          HAVING (max(occurred),item_id)<(COALESCE(CAST(:#{#window.beforeAt()} AS timestamptz),'infinity'),:#{#window.beforeId()})
          ORDER BY latest DESC,item_id DESC LIMIT :#{#window.pageSize()}
        )
        SELECT e.item_id,e.document_id,e.version,e.reader_registration,e.outline_revision,e.published_at,
               e.created_by_subject,e.created_by_name,e.occurred,e.kind,e.actor,e.actor_name,e.event_id
        FROM page p JOIN events e ON p.item_id=e.item_id
        ORDER BY p.latest DESC,e.item_id DESC,e.occurred DESC,e.event_id
        """)
    List<Occurrence> occurrences(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("item") long item,
            @Param("allowed") String[] allowed,
            @Param("window") Window window);

    /** What a list of documents needs beside their occurrences. {@code updated} counts every edit, also an unnamed one. */
    record Listed(
            long itemId,
            String nativeId,
            @Nullable String parent,
            @Nullable String title,
            long registration,
            @Nullable Instant updated) {}

    @NativeQuery("SELECT i.id,d.document_id,d.parent_document_id,d.title,d.reader_registration,d.outline_updated_at "
            + IMPORTED + SELECTED)
    List<Listed> listed(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("item") long item);

    @NativeQuery("SELECT DISTINCT place.id " + IMPORTED + " JOIN outline.collection place "
            + OutlineDocumentRepository.COLLECTION + SELECTED)
    List<Long> visibleCollections(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("item") long item);

    record OpenComment(long itemId, String author, Instant created) {}

    /** The comments that start a discussion which nobody resolved, on the revision that is shown. */
    @NativeQuery("SELECT i.id,e.author_subject,e.created_at " + IMPORTED + """
        JOIN outline.comment e ON e.workspace_id=d.workspace_id AND e.connection_id=d.connection_id AND e.document_id=d.id
        """
            + SELECTED + CURRENT_COMMENT + " AND e.parent_comment_id IS NULL AND e.resolved_at IS NULL")
    List<OpenComment> openComments(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("item") long item);

    record Content(
            long id,
            @Nullable String body,
            @Nullable String icon,
            @Nullable String color) {}

    /**
     * The text of the revision of the snapshot, as for its comments and their number. The version of the row is no
     * condition: a sync that confirms the same revision raises it, also between two reads of one check.
     */
    @NativeQuery("SELECT d.id,CASE WHEN d.content_hash IS NOT NULL THEN d.body_markdown END, place.icon, place.color "
            + IMPORTED + " LEFT JOIN outline.collection place " + OutlineDocumentRepository.COLLECTION
            + SELECTED
            + " AND d.id=:#{#snapshot.documentId()}"
            + " AND d.outline_revision=:#{#snapshot.revision()}")
    Optional<Content> content(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("item") long item,
            @Param("snapshot") Occurrence snapshot);

    record Comment(
            String id,
            @Nullable String parent,
            String author,
            @Nullable String authorName,
            Instant created,
            Instant updated,
            String body,
            @Nullable String anchor,
            @Nullable Instant resolved,
            @Nullable String resolver) {}

    @NativeQuery("""
        SELECT e.comment_id,e.parent_comment_id,e.author_subject,
               CASE WHEN e.author_subject=d.created_by_subject THEN d.created_by_name
                    WHEN e.author_subject=d.updated_by_subject THEN d.updated_by_name END AS author_name,
               e.created_at,e.updated_at,e.body,e.anchor_text,
               e.resolved_at,e.resolver_subject
        """ + IMPORTED + """
        JOIN outline.comment e ON e.workspace_id=d.workspace_id AND e.connection_id=d.connection_id AND e.document_id=d.id
        """ + SELECTED + """
          AND d.id=:#{#snapshot.documentId()} AND d.outline_revision=:#{#snapshot.revision()}
        """ + CURRENT_COMMENT + """
          AND (e.resolved_at IS NULL OR (btrim(e.resolver_subject)<>''
               AND e.resolved_at<=:#{#reader.now()}))
        ORDER BY e.created_at,e.comment_id
        """)
    List<Comment> comments(
            @Param("workspaceId") long workspaceId,
            @Param("source") Server source,
            @Param("reader") Reader reader,
            @Param("item") long item,
            @Param("snapshot") Occurrence snapshot);

    /** The size of each whole list, also of entries that this reader cannot see. Null when the list is not whole. */
    record Stored(@Nullable Long comments, @Nullable Long revisions) {}

    @NativeQuery("""
        SELECT CASE WHEN d.comments_revision=d.outline_revision THEN (SELECT count(*) FROM outline.comment e
                 WHERE e.workspace_id=d.workspace_id AND e.connection_id=d.connection_id AND e.document_id=d.id) END,
               CASE WHEN d.revisions_revision=d.outline_revision THEN (SELECT count(*) FROM outline.revision e
                 WHERE e.workspace_id=d.workspace_id AND e.connection_id=d.connection_id AND e.document_id=d.id) END
        FROM outline.document d
        WHERE d.workspace_id=:workspaceId AND d.connection_id=:connectionId AND d.id=:#{#snapshot.documentId()}
          AND d.outline_revision=:#{#snapshot.revision()}
        """)
    Optional<Stored> stored(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("snapshot") Occurrence snapshot);

    record Relative(
            long rootItem,
            long rootDocument,
            long connection,
            long rootVersion,
            long revision,
            long targetItem,
            long targetDocument,
            long targetVersion,
            boolean parent) {}

    /** A separate candidate bound for each root, with the parent first. Both versions must survive admission. */
    @NativeQuery("""
        SELECT root.id AS root_item,r.id AS root_doc,r.connection_id,r.version AS root_version,r.outline_revision,
               link.item_id,link.document_id,link.version,link.parent
        FROM item root JOIN outline.document r ON r.workspace_id=root.workspace_id
          AND r.item_id=root.id
        CROSS JOIN LATERAL (
          SELECT i.id AS item_id,d.id AS document_id,d.version,
                 (d.document_id IS NOT DISTINCT FROM r.parent_document_id) AS parent
        """ + IMPORTED + """
          WHERE d.workspace_id=r.workspace_id AND d.connection_id=r.connection_id AND d.id<>r.id
            AND d.collection_id=r.collection_id AND d.reader_registration=r.reader_registration
            AND d.reader_generation=r.reader_generation AND d.deleted_at IS NULL
            AND (d.document_id=r.parent_document_id OR d.parent_document_id=r.document_id)
          ORDER BY parent DESC,d.id LIMIT 100
        ) link
        WHERE root.workspace_id=:workspaceId AND root.id IN (:roots) AND root.removed_at IS NULL
          AND root.source_tool='OUTLINE' AND root.kind='outline.document'
          AND r.outline_revision IS NOT NULL AND r.deleted_at IS NULL
        ORDER BY root.id,link.parent DESC,link.document_id
        """)
    List<Relative> relatives(@Param("workspaceId") long workspaceId, @Param("roots") List<Long> roots);
}
