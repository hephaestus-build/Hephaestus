package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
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
    private final ItemDescriptorRegistry descriptors;
    private final WorkReferences references;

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
        return descriptors
                .descriptorFor(item.kind())
                .flatMap(descriptor -> descriptor.sharedPlace(item.id()))
                .map(name -> workspaceId + "/" + item.server() + "/" + name)
                .orElseGet(() -> Long.toString(itemId));
    }

    @Override
    @Transactional(readOnly = true)
    public String noun(long workspaceId, long itemId) {
        var kind = item(workspaceId, itemId).kind();
        return tool(workspaceId, itemId)
                .map(tool -> references
                        .noun(IntegrationKind.fromName(tool.provider().toUpperCase(Locale.ROOT)), kind)
                        .one())
                .or(() -> descriptors
                        .descriptorFor(kind)
                        .map(descriptor -> descriptor.words().name().one()))
                .orElse("work");
    }

    @Override
    @Transactional(readOnly = true)
    public boolean onItem(long workspaceId, long itemId, String thread) {
        return descriptors
                .descriptorFor(item(workspaceId, itemId).kind())
                .filter(descriptor -> descriptor.onItem(thread))
                .isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Selected> selected(long workspaceId, long itemId) {
        return tool(workspaceId, itemId);
    }

    private Optional<Selected> tool(long workspaceId, long itemId) {
        return jdbc.sql("""
            SELECT source_tool, acting_connection_id FROM item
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
        return jdbc.sql("""
            SELECT acting_connection_id FROM item WHERE workspace_id=? AND id=? AND removed_at IS NULL
            AND (submission_id IS NOT NULL OR acting_connection_id IS NOT NULL) FOR SHARE
            """)
                .params(workspaceId, itemId)
                .query((rs, n) -> Optional.ofNullable(rs.getObject(1, Long.class)))
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("No acting connection for this work"));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForAction(Principal owner, long itemId) {
        return hold(owner, itemId, true).isPresent();
    }

    /** The descriptor must come from the same locked item as the acting connection. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ItemDescriptor> actionTarget(Principal owner, long itemId) {
        return hold(owner, itemId, true).flatMap(descriptors::descriptorFor);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ItemKind> hold(Principal owner, long itemId) {
        return hold(owner, itemId, false);
    }

    private Optional<ItemKind> hold(Principal owner, long itemId, boolean writing) {
        return jdbc.sql("""
            SELECT i.kind FROM item i JOIN item_connection c
              ON c.workspace_id=i.workspace_id AND c.item_id=i.id
            WHERE i.workspace_id=? AND i.id=? AND c.connection_id=?
              AND i.server_id=? AND i.source_tool=? AND i.removed_at IS NULL
              AND (NOT ? OR i.acting_connection_id=c.connection_id)
            FOR SHARE OF i,c
            """)
                .params(
                        owner.workspace(),
                        itemId,
                        owner.connection(),
                        owner.server(),
                        owner.integration().toUpperCase(Locale.ROOT),
                        writing)
                .query((rs, n) -> new ItemKind(rs.getString(1)))
                .optional();
    }
}
