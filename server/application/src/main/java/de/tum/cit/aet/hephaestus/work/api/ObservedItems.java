package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** An item can remain after a connection stops supplying it. */
@Component
@RequiredArgsConstructor
public class ObservedItems {
    private final JdbcTemplate jdbc;
    private final ItemDescriptorRegistry descriptors;

    public record Selected(String provider, Optional<Long> connection) {}

    @Transactional(readOnly = true)
    public Optional<Selected> selected(long workspaceId, long itemId) {
        return jdbc
                .query(
                        """
            SELECT source_tool, acting_connection_id FROM item
            WHERE workspace_id=? AND id=? AND source_tool IS NOT NULL AND removed_at IS NULL
            """,
                        (rs, n) -> new Selected(
                                rs.getString(1).toLowerCase(Locale.ROOT),
                                Optional.ofNullable(rs.getObject(2, Long.class))),
                        workspaceId,
                        itemId)
                .stream()
                .findFirst();
    }

    /** Local submissions have no provider. A provider item must have a selected connection. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> acting(long workspaceId, long itemId) {
        return jdbc
                .query("""
            SELECT acting_connection_id FROM item WHERE workspace_id=? AND id=? AND removed_at IS NULL
            AND (submission_id IS NOT NULL OR acting_connection_id IS NOT NULL) FOR SHARE
            """, (rs, n) -> Optional.ofNullable(rs.getObject(1, Long.class)), workspaceId, itemId)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No acting connection for this work"));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForAction(Principal owner, long itemId) {
        return hold(owner, itemId, true).isPresent();
    }

    /** The descriptor must come from the same locked item as the acting connection. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ItemDescriptor> actionTarget(Principal owner, long itemId) {
        return hold(owner, itemId, true).flatMap(descriptors::descriptorFor);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ItemKind> hold(Principal owner, long itemId) {
        return hold(owner, itemId, false);
    }

    private Optional<ItemKind> hold(Principal owner, long itemId, boolean writing) {
        return jdbc
                .query(
                        """
            SELECT i.kind FROM item i JOIN item_connection c
              ON c.workspace_id=i.workspace_id AND c.item_id=i.id
            WHERE i.workspace_id=? AND i.id=? AND c.connection_id=?
              AND i.server_id=? AND i.source_tool=? AND i.removed_at IS NULL
              AND (NOT ? OR i.acting_connection_id=c.connection_id)
            FOR SHARE OF i,c
            """,
                        (rs, n) -> new ItemKind(rs.getString(1)),
                        owner.workspace(),
                        itemId,
                        owner.connection(),
                        owner.server(),
                        owner.integration().toUpperCase(Locale.ROOT),
                        writing)
                .stream()
                .findFirst();
    }
}
