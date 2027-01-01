package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import static de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineReaders.MAX_AGE;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.CollectionAccess;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OutlineMembershipRepository {
    private final OwnerScope owners;
    private final JdbcTemplate jdbc;

    /** Lock shared groups in ID order after the collection. A later sync must not lose its users to an earlier one. */
    public void replace(
            OutlineCollection collection,
            Instant requestedAt,
            CollectionAccess access,
            Map<String, List<String>> members,
            Map<String, Long> links) {
        long workspace = collection.getWorkspaceId(),
                connection = collection.getConnectionId(),
                id = collection.getId();
        clearCollection(workspace, connection, id);
        var rows = new ArrayList<Object[]>();
        for (var group : access.groups().stream()
                .sorted(Comparator.comparing(g -> g.id()))
                .toList()) {
            int updated =
                    jdbc.update("""
                INSERT INTO outline."group" AS g(workspace_id,connection_id,group_id,name,synced_at)
                VALUES(?,?,?,?,?)
                ON CONFLICT (workspace_id,connection_id,group_id) DO UPDATE
                SET name=excluded.name,synced_at=excluded.synced_at WHERE g.synced_at<excluded.synced_at
                """, workspace, connection, group.id(), group.name(), Timestamp.from(requestedAt));
            if (updated == 1) {
                jdbc.update(
                        "DELETE FROM outline.group_membership WHERE workspace_id=? AND connection_id=? AND group_id=?",
                        workspace,
                        connection,
                        group.id());
                for (String user : Objects.requireNonNull(members.get(group.id()))) {
                    var link = links.get(user);
                    if (link != null) rows.add(new Object[] {workspace, connection, group.id(), link});
                }
            }
            jdbc.update("""
                INSERT INTO outline.collection_group_membership(workspace_id,connection_id,collection_id,group_id,permission)
                VALUES(?,?,?,?,?)
                """, workspace, connection, id, group.id(), group.permission());
        }
        if (!rows.isEmpty()) jdbc.batchUpdate("""
            INSERT INTO outline.group_membership(workspace_id,connection_id,group_id,identity_id) VALUES(?,?,?,?)
            """, rows);
        rows.clear();
        for (var person : access.people()) {
            var link = links.get(person.subject());
            if (link != null) rows.add(new Object[] {workspace, connection, id, link, person.permission()});
        }
        if (!rows.isEmpty()) jdbc.batchUpdate("""
            INSERT INTO outline.collection_membership(workspace_id,connection_id,collection_id,identity_id,permission)
            VALUES(?,?,?,?,?)
            """, rows);
        collection.setMembershipsSyncedAt(requestedAt);
        deleteUnusedGroups(workspace, connection);
    }

    /** The caller locked the document and verified its version and collection registration. */
    public void replaceUsers(
            long workspace,
            long connection,
            OutlineDocumentSnapshot document,
            Instant requestedAt,
            List<DocumentUser> users,
            Map<String, Long> links) {
        owners.keepWorkspaceJob(workspace);
        jdbc.update(
                "DELETE FROM outline.document_user WHERE workspace_id=? AND connection_id=? AND document_id=?",
                workspace,
                connection,
                document.id());
        var rows = new ArrayList<Object[]>();
        for (var user : users) {
            var link = links.get(user.id());
            if (link != null)
                rows.add(new Object[] {
                    workspace,
                    connection,
                    document.id(),
                    link,
                    document.outlineRevision(),
                    Timestamp.from(requestedAt),
                    user.guest()
                });
        }
        if (!rows.isEmpty()) jdbc.batchUpdate("""
            INSERT INTO outline.document_user(workspace_id,connection_id,document_id,identity_id,revision,checked_at,guest)
            VALUES(?,?,?,?,?,?,?)
            """, rows);
    }

    private void clearCollection(long workspace, long connection, long id) {
        jdbc.update(
                "DELETE FROM outline.collection_membership WHERE workspace_id=? AND connection_id=? AND collection_id=?",
                workspace,
                connection,
                id);
        jdbc.update(
                "DELETE FROM outline.collection_group_membership WHERE workspace_id=? AND connection_id=? AND collection_id=?",
                workspace,
                connection,
                id);
    }

    public void delete(OutlineCollection collection) {
        long workspace = collection.getWorkspaceId(), connection = collection.getConnectionId();
        clearCollection(workspace, connection, collection.getId());
        jdbc.update("""
            DELETE FROM outline.document_user u USING outline.document d
            WHERE d.workspace_id=? AND d.connection_id=? AND d.collection_id=?
              AND u.workspace_id=d.workspace_id AND u.connection_id=d.connection_id AND u.document_id=d.id
            """, workspace, connection, collection.getCollectionId());
        collection.setMembershipsSyncedAt(null);
        deleteUnusedGroups(workspace, connection);
    }

    public void deleteWorkspace(long workspace) {
        owners.keepWorkspaceJob(workspace);
        jdbc.update("DELETE FROM outline.\"group\" WHERE workspace_id=?", workspace);
    }

    public void deleteConnection(long workspace, long connection) {
        owners.keepWorkspaceJob(workspace);
        jdbc.update("DELETE FROM outline.\"group\" WHERE workspace_id=? AND connection_id=?", workspace, connection);
    }

    private void deleteUnusedGroups(long workspace, long connection) {
        jdbc.update("""
            DELETE FROM outline."group" g WHERE g.workspace_id=? AND g.connection_id=? AND NOT EXISTS
                (SELECT 1 FROM outline.collection_group_membership cm WHERE cm.workspace_id=g.workspace_id
                 AND cm.connection_id=g.connection_id AND cm.group_id=g.group_id)
            """, workspace, connection);
    }

    private static final String VISIBLE = """
            WHERE c.workspace_id=? AND c.connection_id=? AND c.id=ANY(?) AND c.state='ENABLED'
              AND c.archived_at IS NULL AND c.memberships_synced_at BETWEEN ? AND ?
            """;

    public record Group(
            long collection, @Nullable String id, @Nullable String name) {}

    public record Member(
            long collection, String subject, @Nullable String group, String permission) {}

    public List<Group> groups(Server server, Collection<Long> shown, Instant now) {
        if (shown.isEmpty()) return List.of();
        owners.keepWorkspaceJob(server.workspaceId());
        return jdbc.query(
                """
            SELECT c.id,g.group_id,g.name FROM outline.collection c
            LEFT JOIN outline.collection_group_membership cm
              ON (cm.workspace_id,cm.connection_id,cm.collection_id)=(c.workspace_id,c.connection_id,c.id)
            LEFT JOIN outline."group" g ON (g.workspace_id,g.connection_id,g.group_id)=(cm.workspace_id,cm.connection_id,cm.group_id)
            """ + VISIBLE + " ORDER BY c.id,g.group_id",
                (rs, n) -> new Group(rs.getLong(1), rs.getString(2), rs.getString(3)),
                parameters(server, shown, now));
    }

    public List<Member> members(Server server, Collection<Long> shown, Instant now) {
        if (shown.isEmpty()) return List.of();
        owners.keepWorkspaceJob(server.workspaceId());
        return jdbc.query(
                """
            SELECT c.id,i.provider_user_key,m.group_id,m.permission FROM outline.collection c
            CROSS JOIN LATERAL (
                SELECT p.identity_id,NULL::text AS group_id,p.permission FROM outline.collection_membership p
                WHERE (p.workspace_id,p.connection_id,p.collection_id)=(c.workspace_id,c.connection_id,c.id)
                UNION ALL
                SELECT gm.identity_id,cm.group_id,cm.permission
                FROM outline.collection_group_membership cm JOIN outline.group_membership gm USING(workspace_id,connection_id,group_id)
                WHERE (cm.workspace_id,cm.connection_id,cm.collection_id)=(c.workspace_id,c.connection_id,c.id)
            ) m JOIN public.identity i ON i.id=m.identity_id AND i.disabled_at IS NULL
            """ + VISIBLE + " ORDER BY c.id,m.group_id NULLS FIRST,i.id",
                (rs, n) -> new Member(
                        rs.getLong(1),
                        Objects.requireNonNull(rs.getString(2)),
                        rs.getString(3),
                        Objects.requireNonNull(rs.getString(4))),
                parameters(server, shown, now));
    }

    private static Object[] parameters(Server server, Collection<Long> shown, Instant now) {
        return new Object[] {
            server.workspaceId(),
            server.connectionId(),
            new SqlArrayValue("bigint", shown.toArray()),
            Timestamp.from(now.minus(MAX_AGE)),
            Timestamp.from(now)
        };
    }
}
