package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.evidence.ShownWork;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The files whose version the person saved. Hephaestus does not store the comments on a file, only what it read of them. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class FigmaShownWork implements ShownWork.Source {
    private final JdbcClient jdbc;

    @Override
    public Map<Long, Instant> of(long workspaceId, PersonScope person) {
        var files = new HashMap<Long, Instant>();
        for (var identity : person.identities())
            jdbc.sql("""
                    SELECT i.id,i.created_at FROM figma.file f
                    JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id AND i.server_id=:server
                    WHERE f.workspace_id=:workspace AND f.version_author_subject=:subject
                    """)
                    .param("server", identity.serverId())
                    .param("workspace", workspaceId)
                    .param("subject", identity.subject())
                    .query((RowCallbackHandler)
                            row -> files.put(row.getLong(1), row.getTimestamp(2).toInstant()));
        return files;
    }
}
