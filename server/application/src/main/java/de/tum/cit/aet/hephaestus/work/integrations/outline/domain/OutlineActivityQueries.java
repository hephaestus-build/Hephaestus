package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineActivityService.Activity;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.Selection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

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

    @Modifying
    @NativeQuery("""
            UPDATE outline.document
            SET outline_comments=COALESCE(CAST(:discussion AS jsonb),outline_comments),
                outline_revisions=COALESCE(CAST(:history AS jsonb),outline_revisions),version=version+1
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND id=:id AND version=:version
            """)
    void replace(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("id") long id,
            @Param("version") long version,
            @Param("discussion") @Nullable String discussion,
            @Param("history") @Nullable String history);

    @NativeQuery("""
            SELECT d.id,d.outline_revision,p.kind,CAST(e.value->>p.date_field AS timestamptz) AS occurred,
                   e.value->>'author' AS author,p.page->'entries'->(e.value->>'parent')->>'author' AS parent_author,
                   e.value->>'resolver' AS resolver,d.reader_registration,d.reader_generation
            FROM outline.document d
            CROSS JOIN LATERAL (VALUES ('COMMENTED',d.outline_comments,'updatedAt'),
                                       ('REVISED',d.outline_revisions,'createdAt')) p(kind,page,date_field)
            CROSS JOIN LATERAL jsonb_each(p.page->'entries') e
            WHERE d.workspace_id=:workspaceId AND d.connection_id=:connectionId
              AND d.id=ANY(CAST(:ids AS bigint[])) AND d.deleted_at IS NULL
              AND p.page->>'registration'=d.reader_registration::text
              AND p.page->>'generation'=d.reader_generation::text
              AND p.page->>'revision'=d.outline_revision::text
              AND e.value->>p.date_field IS NOT NULL AND btrim(e.value->>'author')<>''
              AND (e.value->>'parent' IS NULL OR p.page->'entries'->(e.value->>'parent')->>'author' IS NOT NULL)
              AND (e.value->>'resolvedAt' IS NULL OR e.value->>'resolver' IS NOT NULL)
            """)
    List<Activity> activity(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId, @Param("ids") Long[] ids);

    @Modifying
    @NativeQuery("""
            UPDATE outline.document SET outline_comments=NULL,outline_revisions=NULL
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId
              AND id=ANY(CAST(:ids AS bigint[])) AND deleted_at IS NOT NULL
            """)
    void withdraw(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId, @Param("ids") Long[] ids);
}
