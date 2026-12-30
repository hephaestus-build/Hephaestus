package de.tum.cit.aet.hephaestus.work.outline.domain;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.Selection;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** The two bounded lists share the document lock, retention and version. Entity loads need neither list. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OutlineActivityRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public void replace(
            Access grant,
            Selection selection,
            OutlineDocumentSnapshot doc,
            Optional<List<Comment>> comments,
            Optional<List<Revision>> revisions) {
        if (doc.version() == null || (comments.isEmpty() && revisions.isEmpty())) return;
        long workspaceId = grant.workspaceId();
        long connection = grant.connectionId();
        // confirmListed advanced the version once. Even a redaction between listing and lock invalidates this read.
        var bodies = jdbc.queryForList(
                """
                SELECT body_markdown FROM outline_document
                WHERE workspace_id=? AND connection_id=? AND document_id=? AND id=? AND collection_id=?
                  AND reader_registration=? AND reader_generation=? AND outline_revision=?
                  AND deleted_at IS NULL AND published_at IS NOT NULL AND body_markdown IS NOT NULL
                  AND version=? FOR UPDATE
                """,
                String.class,
                workspaceId,
                connection,
                doc.documentId(),
                doc.id(),
                selection.collectionId(),
                selection.registrationId(),
                selection.generation(),
                doc.outlineRevision(),
                doc.version() + 1);
        if (bodies.isEmpty()) return;
        var discussion = comments.map(page -> {
            var entries = new LinkedHashMap<String, Comment>();
            for (var c : page) {
                entries.put(
                        c.id(),
                        new Comment(
                                c.id(),
                                c.parent(),
                                c.author(),
                                c.createdAt(),
                                c.updatedAt(),
                                c.body(),
                                uniqueAnchor(bodies.getFirst(), c.anchor()),
                                c.resolvedAt(),
                                c.resolver()));
            }
            return encode(selection, doc, entries);
        });
        var history = revisions.map(page -> {
            var entries = new LinkedHashMap<String, Revision>();
            page.forEach(revision -> entries.put(revision.id(), revision));
            return encode(selection, doc, entries);
        });
        jdbc.update(
                """
                UPDATE outline_document
                SET outline_comments=COALESCE(CAST(? AS jsonb),outline_comments),
                    outline_revisions=COALESCE(CAST(? AS jsonb),outline_revisions),version=version+1
                WHERE workspace_id=? AND connection_id=? AND id=? AND version=?
                """,
                discussion.orElse(null),
                history.orElse(null),
                workspaceId,
                connection,
                doc.id(),
                doc.version() + 1);
    }

    private String encode(Selection selection, OutlineDocumentSnapshot doc, Map<String, ?> entries) {
        return mapper.writeValueAsString(Map.of(
                "registration",
                selection.registrationId(),
                "generation",
                selection.generation(),
                "revision",
                Objects.requireNonNull(doc.outlineRevision()),
                "entries",
                entries));
    }

    static @Nullable String uniqueAnchor(@Nullable String body, @Nullable String anchor) {
        if (body == null || anchor == null || anchor.isBlank()) return null;
        int first = body.indexOf(anchor);
        return first >= 0 && body.indexOf(anchor, first + 1) < 0 ? anchor : null;
    }

    /** Only the dated fact and its authors. A reply requires the same document's live parent. */
    public record Activity(
            long id,
            long revision,
            String kind,
            Instant at,
            String author,
            @Nullable String parentAuthor,
            @Nullable String resolver,
            long registration,
            long generation) {
        public List<String> subjects() {
            return Stream.of(author, parentAuthor, resolver)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
        }
    }

    public List<Activity> activity(long workspaceId, long connection, Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.query(
                """
                SELECT d.id,d.outline_revision,p.kind,e.value->>p.date_field,e.value->>'author',
                       p.page->'entries'->(e.value->>'parent')->>'author',e.value->>'resolver',
                       d.reader_registration,d.reader_generation
                FROM outline_document d
                CROSS JOIN LATERAL (VALUES ('COMMENTED',d.outline_comments,'updatedAt'),
                                           ('REVISED',d.outline_revisions,'createdAt')) p(kind,page,date_field)
                CROSS JOIN LATERAL jsonb_each(p.page->'entries') e
                WHERE d.workspace_id=? AND d.connection_id=? AND d.id=ANY(?) AND d.deleted_at IS NULL
                  AND p.page->>'registration'=d.reader_registration::text
                  AND p.page->>'generation'=d.reader_generation::text
                  AND p.page->>'revision'=d.outline_revision::text
                  AND e.value->>'author' IS NOT NULL
                  AND (e.value->>'parent' IS NULL OR p.page->'entries'->(e.value->>'parent')->>'author' IS NOT NULL)
                  AND (e.value->>'resolvedAt' IS NULL OR e.value->>'resolver' IS NOT NULL)
                """,
                (rs, row) -> new Activity(
                        rs.getLong(1),
                        rs.getLong(2),
                        rs.getString(3),
                        Instant.parse(rs.getString(4)),
                        rs.getString(5),
                        rs.getString(6),
                        rs.getString(7),
                        rs.getLong(8),
                        rs.getLong(9)),
                workspaceId,
                connection,
                new SqlArrayValue("bigint", ids.toArray()));
    }

    /** The tombstone write has already advanced the version under this same lock. */
    public void withdraw(long workspaceId, long connection, Collection<Long> ids) {
        if (ids.isEmpty()) return;
        jdbc.update("""
            UPDATE outline_document SET outline_comments=NULL,outline_revisions=NULL
            WHERE workspace_id=? AND connection_id=? AND id=ANY(?) AND deleted_at IS NOT NULL
            """, workspaceId, connection, new SqlArrayValue("bigint", ids.toArray()));
    }
}
