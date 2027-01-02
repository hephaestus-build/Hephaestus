package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileSource.Version;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@Transactional(readOnly = true)
@RequiredArgsConstructor
class FigmaFileRepository {
    private final JdbcClient jdbc;

    record Access(AccessRule.Reader reader, AccessRule.Request request) implements AccessRule.AccessParameters {
        @Override
        public long workspaceId() {
            return reader.workspaceId();
        }

        @Override
        public long connectionId() {
            return reader.connectionId();
        }

        Set<String> subjects() {
            return reader.accountId() > 0
                            && (request.purpose().equals("VIEW")
                                    || request.purpose().equals("PERSONAL"))
                    ? reader.subjects()
                    : Set.of();
        }
    }

    record Selected(
            String item,
            String key,
            String name,
            String editor,
            String version,
            UUID selection,
            boolean shared,
            String scope) {
        ItemContent content() {
            return content(List.of());
        }

        /** The file itself. Its fields need no call to Figma. */
        ItemContent content(List<ItemContent.Person> people) {
            var url = new FigmaFileLink(key, Optional.empty(), Optional.empty()).uri(editor);
            return new ItemContent(
                    item,
                    version,
                    Map.of("name", name, "editor", editor, "scope", scope, "url", url.toASCIIString()),
                    people,
                    Map.of());
        }

        String projection() {
            return "figma:" + selection;
        }
    }

    private static final String SHARED_FROM = """
             FROM figma.file f
             JOIN item_connection ic ON ic.workspace_id=f.workspace_id AND ic.connection_id=f.connection_id AND ic.item_id=f.item_id
             JOIN figma.selection s ON s.workspace_id=f.workspace_id AND s.connection_id=f.connection_id AND s.id=f.selection_id
             JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id AND i.kind='figma.file' AND i.removed_at IS NULL
             JOIN active_connection c ON c.workspace_id=f.workspace_id AND c.connection_id=f.connection_id
                 AND c.kind='FIGMA' AND c.server_id=i.server_id
             WHERE f.workspace_id=?
            """;

    private static final String FROM = SHARED_FROM + " AND f.connection_id=? ";

    private static final String COLUMNS =
            "SELECT f.item_id,i.native_id,f.name,f.editor_type,f.version,s.id,s.workspace_visible,s.scope ";

    private static Selected read(ResultSet row, int index) throws SQLException {
        return new Selected(
                row.getString(1),
                row.getString(2),
                row.getString(3),
                row.getString(4),
                row.getString(5),
                row.getObject(6, UUID.class),
                row.getBoolean(7),
                row.getString(8));
    }

    private JdbcClient.StatementSpec visible(ItemAccess<Access> access, String columns, String suffix) {
        var parameters = access.parameters();
        var version = parameters.reader().version();
        var permitted = access.permitted();
        return jdbc.sql(columns + FROM + """
                AND c.lifecycle_generation=? AND c.credentials_generation=?
                AND (? OR f.item_id::text=ANY(CAST(? AS text[])))
                AND (s.workspace_visible OR EXISTS (
                    SELECT FROM figma.file_access a JOIN figma.member_grant g
                        ON g.workspace_id=a.workspace_id AND g.connection_id=a.connection_id AND g.identity_id=a.identity_id
                    WHERE a.workspace_id=f.workspace_id AND a.connection_id=f.connection_id
                    AND g.lifecycle=c.lifecycle_generation AND g.credentials_encrypted IS NOT NULL
                    AND a.item_id=f.item_id AND a.expires_at>statement_timestamp()
                    AND a.figma_user_id=ANY(CAST(? AS text[]))))
                """ + suffix)
                .params(
                        parameters.workspaceId(),
                        parameters.connectionId(),
                        version.lifecycle(),
                        version.credential(),
                        permitted.isEmpty(),
                        permitted.orElse(Set.of()).toArray(String[]::new),
                        parameters.subjects().toArray(String[]::new));
    }

    public Optional<Selected> item(ItemAccess<Access> access, String item) {
        return visible(access, COLUMNS, " AND f.item_id::text=?")
                .param(item)
                .query(FigmaFileRepository::read)
                .optional();
    }

    /** Known once the event of a new version was handled. The next version clears it. */
    public Optional<PersonIdentity> savedBy(ItemAccess<Access> access, String item, String version) {
        return jdbc.sql("""
                SELECT i.server_id,f.version_author_subject FROM figma.file f
                JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id
                WHERE f.workspace_id=? AND f.connection_id=? AND f.item_id::text=? AND f.version=?
                  AND f.version_author_subject IS NOT NULL
                """)
                .params(access.parameters().workspaceId(), access.parameters().connectionId(), item, version)
                .query((row, index) -> new PersonIdentity(row.getLong(1), row.getString(2), null))
                .optional();
    }

    public Optional<Selected> key(ItemAccess<Access> access, String key) {
        return visible(access, COLUMNS, """
                AND f.item_id=(SELECT id FROM item WHERE workspace_id=f.workspace_id AND server_id=c.server_id
                    AND source_tool=c.kind AND kind='figma.file' AND native_id=?)
                """)
                .param(key)
                .query(FigmaFileRepository::read)
                .optional();
    }

    static boolean folder(String filter) {
        return filter.matches("folder:[0-9]{1,30}");
    }

    public List<Selected> find(ItemAccess<Access> access, String filter, int offset, int limit) {
        String order = " ORDER BY f.name,f.item_id OFFSET ? LIMIT ?";
        JdbcClient.StatementSpec query;
        if (filter.isBlank()) query = visible(access, COLUMNS, order);
        else if (folder(filter))
            query = visible(access, COLUMNS, " AND s.scope=?" + order).param(filter);
        else if (access.parameters().request().purpose().equals("VIEW"))
            query = visible(access, COLUMNS, " AND strpos(lower(f.name),lower(?))>0" + order)
                    .param(filter);
        else
            query = visible(access, COLUMNS, " AND ic.item_id IN (SELECT public.matching_items(?,?,?))" + order)
                    .params(
                            access.parameters().workspaceId(),
                            access.parameters().connectionId(),
                            filter);
        return query.params(offset, limit).query(FigmaFileRepository::read).list();
    }

    public long count(ItemAccess<Access> access) {
        return visible(access, "SELECT count(*) ", "").query(Long.class).single();
    }

    public Optional<Selected> shared(Principal owner, String item) {
        if (!owner.integration().equals("figma")) return Optional.empty();
        return jdbc.sql(COLUMNS + FROM + " AND s.workspace_visible AND c.server_id=? AND f.item_id::text=?")
                .params(owner.workspace(), owner.connection(), owner.server(), item)
                .query(FigmaFileRepository::read)
                .optional();
    }

    public List<Selected> personal(long workspace, long connection, Set<Long> allowed) {
        return jdbc.sql(COLUMNS + FROM + " AND f.item_id=ANY(CAST(? AS bigint[]))")
                .params(workspace, connection, allowed.toArray(Long[]::new))
                .query(FigmaFileRepository::read)
                .list();
    }

    public Map<Long, Version> versions(long workspace, Long[] ids, Collection<ItemRef> items) {
        var result = new HashMap<Long, Version>();
        jdbc.sql(COLUMNS
                        + ", f.connection_id,c.server_id,c.provider_team_id,f.version_author_subject,c.lifecycle_generation,c.credentials_generation "
                        + SHARED_FROM + " AND s.workspace_visible AND f.item_id=ANY(CAST(? AS bigint[]))")
                .params(workspace, ids)
                .query((row, index) -> Map.entry(
                        new ItemRef(workspace, row.getLong(1), FigmaFileDescriptor.FILE, row.getLong(9)),
                        new Version(
                                read(row, index),
                                row.getLong(10),
                                row.getString(11),
                                row.getString(12),
                                row.getLong(13),
                                row.getLong(14))))
                .list()
                .forEach(entry -> {
                    if (items.contains(entry.getKey()))
                        result.put(entry.getKey().itemId(), entry.getValue());
                });
        return result;
    }
}
