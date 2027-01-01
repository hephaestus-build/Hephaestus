package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@Transactional(readOnly = true)
@RequiredArgsConstructor
class FigmaFiles {
    private final OwnerScope owners;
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
        ItemContent title() {
            var address = new FigmaFileLink(key, Optional.empty(), Optional.empty()).uri(editor);
            return new ItemContent(
                    item,
                    version,
                    List.of(
                            new ItemContent.Part("name", ItemContent.Kind.TEXT, name, List.of(address)),
                            new ItemContent.Part("editor", ItemContent.Kind.TEXT, editor, List.of()),
                            new ItemContent.Part("scope", ItemContent.Kind.TEXT, scope, List.of())));
        }

        String projection() {
            return "figma:" + selection;
        }
    }

    static final String SHARED_FROM = """
             FROM figma.file f
             JOIN figma.selection s ON s.workspace_id=f.workspace_id AND s.connection_id=f.connection_id AND s.id=f.selection_id
             JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id AND i.kind='figma.file' AND i.removed_at IS NULL
             JOIN connection c ON c.workspace_id=f.workspace_id AND c.id=f.connection_id AND c.kind='FIGMA' AND c.state='ACTIVE'
             WHERE f.workspace_id=?
            """;

    private static final String FROM = SHARED_FROM + " AND f.connection_id=? ";

    static final String COLUMNS =
            "SELECT f.item_id,i.native_id,f.name,f.editor_type,f.version,s.id,s.workspace_visible,s.scope ";

    static Selected read(ResultSet row, int index) throws SQLException {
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
        owners.keepWorkspaceJob(parameters.workspaceId());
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
                .query(FigmaFiles::read)
                .optional();
    }

    public Optional<Selected> key(ItemAccess<Access> access, String key) {
        return visible(access, COLUMNS, " AND i.native_id=?")
                .param(key)
                .query(FigmaFiles::read)
                .optional();
    }

    public List<Selected> find(ItemAccess<Access> access, String filter, int offset, int limit) {
        if (filter.matches("folder:[0-9]{1,30}"))
            return visible(access, COLUMNS, " AND s.scope=? ORDER BY f.name,f.item_id OFFSET ? LIMIT ?")
                    .params(filter, offset, limit)
                    .query(FigmaFiles::read)
                    .list();
        return visible(
                        access,
                        COLUMNS,
                        " AND strpos(lower(f.name),lower(?))>0 ORDER BY f.name,f.item_id OFFSET ? LIMIT ?")
                .params(filter, offset, limit)
                .query(FigmaFiles::read)
                .list();
    }

    public long count(ItemAccess<Access> access) {
        return visible(access, "SELECT count(*) ", "").query(Long.class).single();
    }

    public Optional<Selected> shared(Principal owner, String item) {
        if (!owner.integration().equals("figma")) return Optional.empty();
        owners.keepWorkspaceJob(owner.workspace());
        return jdbc.sql(COLUMNS + FROM + " AND s.workspace_visible AND c.server_id=? AND f.item_id::text=?")
                .params(owner.workspace(), owner.connection(), owner.server(), item)
                .query(FigmaFiles::read)
                .optional();
    }
}
