package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Resolves a subject on exactly one connection. It grants no permission to read or post. */
@Repository
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class GitHubSubjects {
    private final JdbcClient jdbc;

    public record Subject(long itemId, String nodeId, String nameWithOwner, int number, ItemKind kind) {}

    static final String SUBJECTS = """
            SELECT i.id,w.node_id,r.name_with_owner,w.number,i.kind,i.workspace_id,
                   w.id AS row_id, r.id AS repository_id, i.server_id, w.head_sha, w.updated_at, w.title, w.body,
                   w.state, w.created_at, w.closed_at, w.merged_at,w.draft,w.base_sha,
                   a.native_number AS author, a.type AS author_type, a.provider_user_key AS author_key,
                   c.connection_id, actor.connection_id=c.connection_id AS acting
            FROM item i JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
            JOIN active_connection active ON active.workspace_id=c.workspace_id
                AND active.connection_id=c.connection_id AND active.server_id=i.server_id AND active.kind='GITHUB'
            JOIN item root ON root.workspace_id=c.workspace_id AND root.id=c.parent_item_id
                AND root.kind='github.repository' AND root.removed_at IS NULL
            LEFT JOIN root_actor actor ON actor.acting AND actor.workspace_id=root.workspace_id AND actor.item_id=root.id
            JOIN github.repository r ON r.server_id=root.server_id AND r.native_id=root.native_number
            JOIN github.connected_repository selected ON selected.workspace_id=c.workspace_id
                AND selected.connection_id=c.connection_id AND selected.server_id=r.server_id
                AND selected.native_id=r.native_id AND selected.name_with_owner=r.name_with_owner
            JOIN (
                SELECT 'github.pull_request' AS kind,repository_id,native_id,
                       node_id,number,id,head_sha,updated_at,title,body,author_id,server_id,
                       state,created_at,closed_at,merged_at,draft,base_sha,
                       deleted_at IS NOT NULL OR authored_text_erased AS hidden
                FROM github.pull_request
                UNION ALL
                SELECT 'github.issue',repository_id,native_id,
                       node_id,number,id,NULL,updated_at,title,body,author_id,server_id,
                       state,created_at,closed_at,NULL,NULL,NULL,
                       deleted_at IS NOT NULL OR authored_text_erased
                FROM github.issue
            ) w ON w.kind=i.kind AND w.server_id=i.server_id AND w.repository_id=r.id AND w.native_id=i.native_number
                AND NOT w.hidden
            LEFT JOIN public.provider_user a ON a.id=w.author_id AND a.server_id=w.server_id
            WHERE (a.id IS NULL OR NOT public.person_identity_erased(a.server_id,a.provider_user_key,''))
              AND i.workspace_id=? AND c.connection_id=? AND i.removed_at IS NULL
              AND i.server_id=r.server_id AND btrim(w.node_id)<>'' AND w.updated_at IS NOT NULL
            """;

    public Optional<Subject> find(long workspaceId, long connectionId, long itemId) {
        return unique(jdbc.sql(SUBJECTS + " AND i.id=?").params(workspaceId, connectionId, itemId));
    }

    public Optional<Subject> byNumber(long workspaceId, long connectionId, String nameWithOwner, int number) {
        return unique(jdbc.sql(SUBJECTS + " AND lower(r.name_with_owner)=lower(?) AND w.number=?")
                .params(workspaceId, connectionId, nameWithOwner, number));
    }

    private static Optional<Subject> unique(JdbcClient.StatementSpec query) {
        var matches = query.query((row, index) -> new Subject(
                        row.getLong(1),
                        row.getString(2),
                        row.getString(3),
                        row.getInt(4),
                        new ItemKind(row.getString(5))))
                .list();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }
}
