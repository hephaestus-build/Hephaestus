package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.Selection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The two bounded lists share the document lock, retention and version. Entity loads need neither list. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OutlineActivityRepository {
    private final OutlineActivityQueries queries;
    private final JdbcClient jdbc;

    /** A list that is present is whole, so its revision is stored with it. False when nothing was stored. */
    public boolean replace(
            Access grant,
            Selection selection,
            OutlineDocumentSnapshot doc,
            long expectedVersion,
            Optional<List<Comment>> comments,
            Optional<List<Revision>> revisions) {
        if (doc.version() == null || (comments.isEmpty() && revisions.isEmpty())) return false;
        long workspaceId = grant.workspaceId();
        long connection = grant.connectionId();
        var body = queries.lockBody(workspaceId, connection, selection, doc, expectedVersion);
        if (body.isEmpty()) return false;
        // An erasure can commit between the remote read and this lock. The author of a native id never changes.
        // Only a new resolution can replace an erased resolver.
        comments.ifPresent(page -> {
            jdbc.sql("""
                DELETE FROM outline.comment
                WHERE workspace_id=? AND connection_id=? AND document_id=? AND NOT (comment_id=ANY(?))
                """)
                    .params(
                            workspaceId,
                            connection,
                            doc.id(),
                            new SqlArrayValue(
                                    "varchar", page.stream().map(Comment::id).toArray()))
                    .update();
            var batch = jdbc.sql("""
                INSERT INTO outline.comment AS previous (workspace_id,connection_id,document_id,comment_id,parent_comment_id,
                    author_subject,created_at,updated_at,body,anchor_text,resolved_at,resolver_subject,
                    reader_registration,reader_generation,document_revision)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT (workspace_id,connection_id,document_id,comment_id) DO UPDATE SET
                    parent_comment_id=excluded.parent_comment_id,
                    created_at=excluded.created_at, updated_at=excluded.updated_at, body=CASE WHEN previous.author_subject IS NOT NULL THEN excluded.body END,
                    anchor_text=CASE WHEN previous.author_subject IS NOT NULL THEN excluded.anchor_text END, resolved_at=excluded.resolved_at,
                    resolver_subject=CASE WHEN previous.resolved_at IS NOT DISTINCT FROM excluded.resolved_at THEN previous.resolver_subject ELSE excluded.resolver_subject END, reader_registration=excluded.reader_registration,
                    reader_generation=excluded.reader_generation, document_revision=excluded.document_revision
                """).batch();
            for (var c : page)
                batch.entry(Arrays.asList(
                        workspaceId,
                        connection,
                        doc.id(),
                        c.id(),
                        c.parent(),
                        c.author(),
                        Timestamp.from(c.createdAt()),
                        Timestamp.from(c.updatedAt()),
                        c.body(),
                        OutlinePassage.locate(body.get(), c.anchor())
                                .map(OutlinePassage::text)
                                .orElse(null),
                        c.resolvedAt() == null ? null : Timestamp.from(c.resolvedAt()),
                        c.resolver(),
                        selection.registrationId(),
                        selection.generation(),
                        doc.outlineRevision()));
            batch.update();
        });
        revisions.ifPresent(page -> {
            jdbc.sql("""
                DELETE FROM outline.revision
                WHERE workspace_id=? AND connection_id=? AND document_id=? AND NOT (revision_id=ANY(?))
                """)
                    .params(
                            workspaceId,
                            connection,
                            doc.id(),
                            new SqlArrayValue(
                                    "varchar", page.stream().map(Revision::id).toArray()))
                    .update();
            var batch = jdbc.sql("""
                INSERT INTO outline.revision (workspace_id,connection_id,document_id,revision_id,
                    author_subject,created_at,reader_registration,reader_generation,document_revision)
                VALUES (?,?,?,?,?,?,?,?,?)
                ON CONFLICT (workspace_id,connection_id,document_id,revision_id) DO UPDATE SET
                    created_at=excluded.created_at,
                    reader_registration=excluded.reader_registration, reader_generation=excluded.reader_generation,
                    document_revision=excluded.document_revision
                """).batch();
            for (var r : page)
                batch.entry(Arrays.asList(
                        workspaceId,
                        connection,
                        doc.id(),
                        r.id(),
                        r.author(),
                        Timestamp.from(r.createdAt()),
                        selection.registrationId(),
                        selection.generation(),
                        doc.outlineRevision()));
            batch.update();
        });
        queries.advance(
                workspaceId, connection, doc.id(), expectedVersion, comments.isPresent(), revisions.isPresent());
        return true;
    }

    /** A document gives up its turn before the request, so one that always fails cannot keep the others waiting. */
    public void tried(long workspaceId, long connection, long document) {
        queries.tried(workspaceId, connection, document);
    }

    /** Outline limited the calls before this document was read, so it keeps its turn. */
    public void next(long workspaceId, long connection, long document) {
        queries.next(workspaceId, connection, document);
    }

    /**
     * Somebody opened this document, so its turn is next. False when its lists are whole, or were asked for a short time
     * ago.
     */
    public boolean opened(long workspaceId, long connection, long document) {
        return queries.opened(workspaceId, connection, document) == 1;
    }

    /** A comment changed and its list was not stored. The list is no longer whole, and its document is next. */
    public void missedComments(long workspaceId, long connection, long document) {
        queries.missedComments(workspaceId, connection, document);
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
        return queries.activity(workspaceId, connection, ids.toArray(Long[]::new));
    }

    public void withdraw(long workspaceId, long connection, Collection<Long> ids) {
        if (ids.isEmpty()) return;
        jdbc.sql("""
            DELETE FROM outline.document_collaborator
            WHERE workspace_id=? AND connection_id=? AND document_id=ANY(?)
            """)
                .params(workspaceId, connection, new SqlArrayValue("bigint", ids.toArray()))
                .update();
        jdbc.sql("""
            DELETE FROM outline.document_user
            WHERE workspace_id=? AND connection_id=? AND document_id=ANY(?)
            """)
                .params(workspaceId, connection, new SqlArrayValue("bigint", ids.toArray()))
                .update();
        jdbc.sql("""
            DELETE FROM outline.comment WHERE workspace_id=? AND connection_id=? AND document_id=ANY(?)
            """)
                .params(workspaceId, connection, new SqlArrayValue("bigint", ids.toArray()))
                .update();
        jdbc.sql("""
            DELETE FROM outline.revision WHERE workspace_id=? AND connection_id=? AND document_id=ANY(?)
            """)
                .params(workspaceId, connection, new SqlArrayValue("bigint", ids.toArray()))
                .update();
    }
}
