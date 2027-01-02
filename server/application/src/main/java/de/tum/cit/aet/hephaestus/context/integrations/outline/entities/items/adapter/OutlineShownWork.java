package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.adapter;

import de.tum.cit.aet.hephaestus.context.evidence.ShownWork;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.identity.OutlinePersonSubjects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The documents that the person wrote, edited, worked on or commented on. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class OutlineShownWork implements ShownWork.Source {
    private final JdbcClient jdbc;
    private final OutlinePersonSubjects subjects;

    @Override
    public Map<Long, Instant> of(long workspaceId, PersonScope person) {
        var documents = new HashMap<Long, Instant>();
        for (var at : subjects.of(person)) {
            if (at.workspaceId() != workspaceId) continue;
            jdbc.sql("""
                    SELECT i.id,i.created_at FROM outline.document d JOIN item i ON i.workspace_id=d.workspace_id AND i.id=d.item_id
                    WHERE d.workspace_id=:workspace AND d.connection_id=:connection AND d.id IN (
                        SELECT w.id FROM outline.document w WHERE w.workspace_id=:workspace AND w.connection_id=:connection
                          AND :subject IN (w.created_by_subject,w.updated_by_subject)
                        UNION SELECT a.document_id FROM outline.document_collaborator a
                        WHERE a.workspace_id=:workspace AND a.connection_id=:connection AND a.collaborator_subject=:subject
                        UNION SELECT r.document_id FROM outline.revision r
                        WHERE r.workspace_id=:workspace AND r.connection_id=:connection AND r.author_subject=:subject
                        UNION SELECT c.document_id FROM outline.comment c
                        WHERE c.workspace_id=:workspace AND c.connection_id=:connection AND c.author_subject=:subject)
                    """)
                    .param("workspace", workspaceId)
                    .param("connection", at.connectionId())
                    .param("subject", at.subject())
                    .query((RowCallbackHandler) row ->
                            documents.put(row.getLong(1), row.getTimestamp(2).toInstant()));
        }
        return documents;
    }
}
