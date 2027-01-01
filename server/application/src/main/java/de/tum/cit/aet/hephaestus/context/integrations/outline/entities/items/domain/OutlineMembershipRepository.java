package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import static de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders.MAX_AGE;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Server;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.CollectionAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OutlineMembershipRepository {
    private final JdbcClient jdbc;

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
        var groups = jdbc.sql("""
            INSERT INTO outline.group_membership(workspace_id,connection_id,group_id,identity_id) VALUES(?,?,?,?)
            """).batch();
        for (var group : access.groups().stream()
                .sorted(Comparator.comparing(g -> g.id()))
                .toList()) {
            int updated = jdbc.sql("""
                INSERT INTO outline."group" AS g(workspace_id,connection_id,group_id,name,synced_at)
                VALUES(?,?,?,?,?)
                ON CONFLICT (workspace_id,connection_id,group_id) DO UPDATE
                SET name=excluded.name,synced_at=excluded.synced_at WHERE g.synced_at<excluded.synced_at
                """)
                    .params(workspace, connection, group.id(), group.name(), Timestamp.from(requestedAt))
                    .update();
            if (updated == 1) {
                jdbc.sql("DELETE FROM outline.group_membership WHERE workspace_id=? AND connection_id=? AND group_id=?")
                        .params(workspace, connection, group.id())
                        .update();
                for (String user : Objects.requireNonNull(members.get(group.id()))) {
                    var link = links.get(user);
                    if (link != null) groups.entry(List.of(workspace, connection, group.id(), link));
                }
            }
            jdbc.sql("""
                INSERT INTO outline.collection_group_membership(workspace_id,connection_id,collection_id,group_id,permission)
                VALUES(?,?,?,?,?)
                """)
                    .params(workspace, connection, id, group.id(), group.permission())
                    .update();
        }
        groups.update();
        var people = jdbc.sql("""
            INSERT INTO outline.collection_membership(workspace_id,connection_id,collection_id,identity_id,permission)
            VALUES(?,?,?,?,?)
            """).batch();
        for (var person : access.people()) {
            var link = links.get(person.subject());
            if (link != null) people.entry(List.of(workspace, connection, id, link, person.permission()));
        }
        people.update();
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
        jdbc.sql("DELETE FROM outline.document_user WHERE workspace_id=? AND connection_id=? AND document_id=?")
                .params(workspace, connection, document.id())
                .update();
        var readers = jdbc.sql("""
            INSERT INTO outline.document_user(workspace_id,connection_id,document_id,identity_id,revision,checked_at,guest)
            VALUES(?,?,?,?,?,?,?)
            """).batch();
        for (var user : users) {
            var link = links.get(user.id());
            if (link != null)
                readers.entry(List.of(
                        workspace,
                        connection,
                        document.id(),
                        link,
                        document.outlineRevision(),
                        Timestamp.from(requestedAt),
                        user.guest()));
        }
        readers.update();
    }

    private void clearCollection(long workspace, long connection, long id) {
        jdbc.sql(
                        "DELETE FROM outline.collection_membership WHERE workspace_id=? AND connection_id=? AND collection_id=?")
                .params(workspace, connection, id)
                .update();
        jdbc.sql(
                        "DELETE FROM outline.collection_group_membership WHERE workspace_id=? AND connection_id=? AND collection_id=?")
                .params(workspace, connection, id)
                .update();
    }

    public void delete(OutlineCollection collection) {
        long workspace = collection.getWorkspaceId(), connection = collection.getConnectionId();
        clearCollection(workspace, connection, collection.getId());
        jdbc.sql("""
            DELETE FROM outline.document_user u USING outline.document d
            WHERE d.workspace_id=? AND d.connection_id=? AND d.collection_id=?
              AND u.workspace_id=d.workspace_id AND u.connection_id=d.connection_id AND u.document_id=d.id
            """)
                .params(workspace, connection, collection.getCollectionId())
                .update();
        collection.setMembershipsSyncedAt(null);
        deleteUnusedGroups(workspace, connection);
    }

    public void deleteWorkspace(long workspace) {
        jdbc.sql("DELETE FROM outline.\"group\" WHERE workspace_id=?")
                .params(workspace)
                .update();
    }

    public void deleteConnection(long workspace, long connection) {
        jdbc.sql("DELETE FROM outline.\"group\" WHERE workspace_id=? AND connection_id=?")
                .params(workspace, connection)
                .update();
    }

    private void deleteUnusedGroups(long workspace, long connection) {
        jdbc.sql("""
            DELETE FROM outline."group" g WHERE g.workspace_id=? AND g.connection_id=? AND NOT EXISTS
                (SELECT 1 FROM outline.collection_group_membership cm WHERE cm.workspace_id=g.workspace_id
                 AND cm.connection_id=g.connection_id AND cm.group_id=g.group_id)
            """).params(workspace, connection).update();
    }

    private static final String VISIBLE = """
            WHERE c.workspace_id=? AND c.connection_id=? AND c.id=ANY(?) AND c.state='ENABLED'
              AND c.archived_at IS NULL AND c.memberships_synced_at > ?
            """;

    public record Group(
            long collection, @Nullable String id, @Nullable String name) {}

    public record Member(
            long collection, String subject, @Nullable String group, String permission) {}

    public List<Group> groups(Server server, Collection<Long> shown, Instant now) {
        if (shown.isEmpty()) return List.of();
        return jdbc.sql("""
            SELECT c.id,g.group_id,g.name FROM outline.collection c
            LEFT JOIN outline.collection_group_membership cm
              ON (cm.workspace_id,cm.connection_id,cm.collection_id)=(c.workspace_id,c.connection_id,c.id)
            LEFT JOIN outline."group" g ON (g.workspace_id,g.connection_id,g.group_id)=(cm.workspace_id,cm.connection_id,cm.group_id)
            """ + VISIBLE + " ORDER BY c.id,g.group_id")
                .params(parameters(server, shown, now))
                .query((rs, n) -> new Group(rs.getLong(1), rs.getString(2), rs.getString(3)))
                .list();
    }

    public List<Member> members(Server server, Collection<Long> shown, Instant now) {
        if (shown.isEmpty()) return List.of();
        return jdbc.sql("""
            SELECT c.id,i.provider_user_key,m.group_id,m.permission FROM outline.collection c
            CROSS JOIN LATERAL (
                SELECT p.identity_id,NULL::text AS group_id,p.permission FROM outline.collection_membership p
                WHERE (p.workspace_id,p.connection_id,p.collection_id)=(c.workspace_id,c.connection_id,c.id)
                UNION ALL
                SELECT gm.identity_id,cm.group_id,cm.permission
                FROM outline.collection_group_membership cm JOIN outline.group_membership gm USING(workspace_id,connection_id,group_id)
                WHERE (cm.workspace_id,cm.connection_id,cm.collection_id)=(c.workspace_id,c.connection_id,c.id)
            ) m JOIN public.identity i ON i.id=m.identity_id AND i.disabled_at IS NULL
            """ + VISIBLE + " ORDER BY c.id,m.group_id NULLS FIRST,i.id")
                .params(parameters(server, shown, now))
                .query((rs, n) -> new Member(
                        rs.getLong(1),
                        Objects.requireNonNull(rs.getString(2)),
                        rs.getString(3),
                        Objects.requireNonNull(rs.getString(4))))
                .list();
    }

    private static Object[] parameters(Server server, Collection<Long> shown, Instant now) {
        return new Object[] {
            server.workspaceId(),
            server.connectionId(),
            new SqlArrayValue("bigint", shown.toArray()),
            Timestamp.from(now.minus(MAX_AGE))
        };
    }
}
