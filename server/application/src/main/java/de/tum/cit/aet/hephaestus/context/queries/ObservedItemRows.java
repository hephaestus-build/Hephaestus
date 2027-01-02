package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** An item can remain after a connection stops supplying it. */
@Repository
@RequiredArgsConstructor
class ObservedItemRows implements ObservedItems {
    private final JdbcClient jdbc;
    private final WorkspaceLocks workspaces;
    private final ConnectionLocks connections;
    private final AccountIdentityQuery identities;
    private final WorkReferences references;
    private final IntegrationManifestRegistry manifests;

    private record Native(ItemKind kind, String id, long server) {}

    private Native item(long workspaceId, long itemId) {
        return jdbc.sql("SELECT kind, native_id, server_id FROM item WHERE workspace_id=? AND id=?")
                .params(workspaceId, itemId)
                .query((rs, n) -> new Native(
                        new ItemKind(rs.getString(1)), Objects.requireNonNullElse(rs.getString(2), ""), rs.getLong(3)))
                .optional()
                .orElseThrow(() -> new SecurityException("Not an item of this workspace"));
    }

    /** A channel can be connected in two workspaces, and two servers can use one ID. */
    @Override
    @Transactional(readOnly = true)
    public String place(long workspaceId, long itemId) {
        var item = item(workspaceId, itemId);
        // The key of a thread is the key of its channel and its first message. People talk in the channel as one place.
        return manifests.common(item.kind()).equals("thread")
                ? workspaceId + "/" + item.server() + "/"
                        + item.id().substring(0, item.id().lastIndexOf('/'))
                : Long.toString(itemId);
    }

    @Override
    @Transactional(readOnly = true)
    public String noun(long workspaceId, long itemId) {
        return references.noun(item(workspaceId, itemId).kind()).one();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean onItem(long workspaceId, long itemId, String thread) {
        // GitHub gives a comment on the whole item no thread of its own. Such comments follow each other.
        return item(workspaceId, itemId).kind().isRepositoryWork() && thread.startsWith("issue:");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Selected> selected(long workspaceId, long itemId) {
        return tool(workspaceId, itemId);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> linked(long workspaceId, long itemId, Set<Long> accounts) {
        var server = jdbc.sql("SELECT server_id FROM item WHERE workspace_id=? AND id=? AND removed_at IS NULL")
                .params(workspaceId, itemId)
                .query((rs, n) -> Optional.ofNullable(rs.getObject(1, Long.class)))
                .optional();
        if (server.isEmpty()) return Set.of();
        if (server.get().isEmpty()) return accounts;
        var tool = server.get().get();
        return identities.activeLinksForAccounts(accounts).entrySet().stream()
                .filter(links -> links.getValue().stream().anyMatch(link -> tool.equals(link.serverId())))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    private Optional<Selected> tool(long workspaceId, long itemId) {
        return jdbc.sql("""
            SELECT source_tool, public.acting_connection(workspace_id,id) FROM item
            WHERE workspace_id=? AND id=? AND source_tool IS NOT NULL AND removed_at IS NULL
            """)
                .params(workspaceId, itemId)
                .query((rs, n) -> new Selected(
                        rs.getString(1).toLowerCase(Locale.ROOT), Optional.ofNullable(rs.getObject(2, Long.class))))
                .optional();
    }

    /** Local submissions have no provider. A provider item must have a selected connection. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> acting(long workspaceId, long itemId) {
        if (!workspaces.holdActive(workspaceId)) throw new IllegalArgumentException("Workspace unavailable");
        var actor = locked(workspaceId, itemId);
        if (actor.isPresent()) return actor;
        if (jdbc.sql("""
                    SELECT id FROM item WHERE workspace_id=? AND id=? AND submission_id IS NOT NULL
                      AND removed_at IS NULL FOR SHARE
                    """)
                .params(workspaceId, itemId)
                .query(Long.class)
                .optional()
                .isEmpty()) throw new IllegalArgumentException("No acting connection for this work");
        return Optional.empty();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> holdActingConnection(long workspaceId, long itemId) {
        return workspaces.holdActive(workspaceId) ? locked(workspaceId, itemId) : Optional.empty();
    }

    private Optional<Long> locked(long workspace, long item) {
        return current(workspace, item)
                .filter(connection -> lockPath(workspace, connection, item))
                .filter(connection ->
                        current(workspace, item).filter(connection::equals).isPresent());
    }

    private Optional<Long> current(long workspace, long item) {
        return jdbc.sql("SELECT public.acting_connection(?,?)")
                .params(workspace, item)
                .query(Long.class)
                .optional();
    }

    // A grant, pause or withdrawal can change while waiting. Read the actor in a later statement.
    private boolean lockPath(long workspace, long connection, long item) {
        if (!connections.shareActive(workspace, connection)) return false;
        return jdbc.sql("""
            SELECT i.id FROM item i
            JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.connection_id=? AND c.item_id=?
            LEFT JOIN item_connection parent ON parent.workspace_id=c.workspace_id
                AND parent.connection_id=c.connection_id AND parent.item_id=c.parent_item_id
            WHERE i.workspace_id=? AND i.id IN (c.item_id,c.parent_item_id,parent.parent_item_id)
            ORDER BY i.id FOR SHARE OF i
            """)
                .params(connection, item, workspace)
                .query(Long.class)
                .list()
                .contains(item);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForAction(Principal owner, long itemId) {
        // This action was admitted under the original choice. A new choice cannot move its receipt.
        return hold(owner, itemId, true, false).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdToAct(Principal owner, long itemId) {
        return hold(owner, itemId, true, true).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ItemKind> hold(Principal owner, long itemId) {
        return hold(owner, itemId, false, false);
    }

    private Optional<ItemKind> hold(Principal owner, long itemId, boolean writing, boolean starting) {
        // An admin chooses under the workspace lock. Read the choice after any wait for that lock.
        if (writing
                && (!workspaces.holdActive(owner.workspace())
                        || !lockPath(owner.workspace(), owner.connection(), itemId))) return Optional.empty();
        return jdbc.sql("""
            SELECT i.kind FROM item i JOIN item_connection c
              ON c.workspace_id=i.workspace_id AND c.item_id=i.id
            WHERE i.workspace_id=? AND i.id=? AND c.connection_id=?
              AND i.server_id=? AND i.source_tool=? AND i.removed_at IS NULL
              AND (NOT ? OR EXISTS (SELECT FROM item_actor a
                 WHERE a.workspace_id=i.workspace_id AND a.item_id=i.id AND a.connection_id=c.connection_id
                   AND (NOT ? OR a.acting)))
            FOR SHARE OF i,c
            """)
                .params(
                        owner.workspace(),
                        itemId,
                        owner.connection(),
                        owner.server(),
                        owner.integration().toUpperCase(Locale.ROOT),
                        writing,
                        starting)
                .query((rs, n) -> new ItemKind(rs.getString(1)))
                .optional();
    }
}
