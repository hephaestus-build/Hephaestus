package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActivityRepository.Activity;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.Selection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface OutlineActivityQueries extends Repository<OutlineDocument, Long> {
    @NativeQuery("""
            SELECT body_markdown FROM outline.document
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId
              AND document_id=:#{#document.documentId()} AND id=:#{#document.id()}
              AND collection_id=:#{#selection.collectionId()} AND reader_registration=:#{#selection.registrationId()}
              AND reader_generation=:#{#selection.generation()} AND outline_revision=:#{#document.outlineRevision()}
              AND deleted_at IS NULL AND published_at IS NOT NULL AND body_markdown IS NOT NULL
              AND version=:version FOR UPDATE
            """)
    Optional<String> lockBody(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("selection") Selection selection,
            @Param("document") OutlineDocumentSnapshot document,
            @Param("version") long version);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE outline.document SET version=version+1,
                comments_revision=CASE WHEN :comments THEN outline_revision ELSE comments_revision END,
                revisions_revision=CASE WHEN :revisions THEN outline_revision ELSE revisions_revision END
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND id=:id AND version=:version
            """)
    void advance(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("id") long id,
            @Param("version") long version,
            @Param("comments") boolean comments,
            @Param("revisions") boolean revisions);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE outline.document SET activity_tried_at=clock_timestamp()
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND id=:id
            """)
    void tried(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId, @Param("id") long id);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE outline.document SET activity_tried_at='epoch'
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND id=:id
            """)
    void next(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId, @Param("id") long id);

    /** A row that a sync holds now is being read or written anyway, and the reader must not wait for it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE outline.document SET activity_tried_at='epoch'
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND id=(
                SELECT d.id FROM outline.document d
                WHERE d.workspace_id=:workspaceId AND d.connection_id=:connectionId AND d.id=:id
                  AND (d.comments_revision IS DISTINCT FROM d.outline_revision
                    OR d.revisions_revision IS DISTINCT FROM d.outline_revision)
                  AND (d.activity_tried_at IS NULL OR d.activity_tried_at<clock_timestamp()-INTERVAL '10 minutes')
                FOR UPDATE SKIP LOCKED)
            """)
    int opened(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId, @Param("id") long id);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE outline.document SET comments_revision=NULL,activity_tried_at='epoch',version=version+1
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND id=:id
            """)
    void missedComments(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId, @Param("id") long id);

    @NativeQuery("""
            SELECT d.id,d.outline_revision,a.kind,a.occurred,a.author,a.parent_author,a.resolver,
                   d.reader_registration,d.reader_generation
            FROM outline.document d
            CROSS JOIN LATERAL (
                SELECT 'COMMENTED' AS kind,c.updated_at AS occurred,c.author_subject AS author,
                       p.author_subject AS parent_author,c.resolver_subject AS resolver
                FROM outline.comment c
                LEFT JOIN outline.comment p ON p.workspace_id=c.workspace_id AND p.connection_id=c.connection_id
                    AND p.document_id=c.document_id AND p.comment_id=c.parent_comment_id
                    AND p.reader_registration=c.reader_registration AND p.reader_generation=c.reader_generation
                    AND p.document_revision=c.document_revision
                WHERE c.workspace_id=d.workspace_id AND c.connection_id=d.connection_id AND c.document_id=d.id
                    AND c.reader_registration=d.reader_registration AND c.reader_generation=d.reader_generation
                    AND c.document_revision=d.outline_revision AND btrim(c.author_subject)<>''
                    AND (c.parent_comment_id IS NULL OR p.author_subject IS NOT NULL)
                    AND (c.resolved_at IS NULL OR c.resolver_subject IS NOT NULL)
                UNION ALL
                SELECT 'REVISED',r.created_at,r.author_subject,NULL,NULL
                FROM outline.revision r
                WHERE r.workspace_id=d.workspace_id AND r.connection_id=d.connection_id AND r.document_id=d.id
                    AND r.reader_registration=d.reader_registration AND r.reader_generation=d.reader_generation
                    AND r.document_revision=d.outline_revision AND btrim(r.author_subject)<>''
            ) a
            WHERE d.workspace_id=:workspaceId AND d.connection_id=:connectionId
              AND d.id=ANY(CAST(:ids AS bigint[])) AND d.deleted_at IS NULL
            """)
    List<Activity> activity(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId, @Param("ids") Long[] ids);
}
