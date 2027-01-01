package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Lock the exact import. An item can still be here through a second connection after this import ended. */
@Component
@RequiredArgsConstructor
public class ObservedItems {
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ItemKind> hold(Principal owner, long itemId) {
        return jdbc
                .query(
                        """
            SELECT i.kind FROM item i JOIN item_connection c
              ON c.workspace_id=i.workspace_id AND c.item_id=i.id
              AND c.server_id=i.server_id AND c.source_tool=i.source_tool
            WHERE i.workspace_id=? AND i.id=? AND c.connection_id=?
              AND c.server_id=? AND c.source_tool=? AND c.ended_at IS NULL AND i.removed_at IS NULL
            FOR SHARE OF i,c
            """,
                        (rs, n) -> new ItemKind(rs.getString(1)),
                        owner.workspace(),
                        itemId,
                        owner.connection(),
                        owner.server(),
                        owner.integration().toUpperCase(Locale.ROOT))
                .stream()
                .findFirst();
    }
}
