package de.tum.cit.aet.hephaestus.context.entities.events;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What the recorded events changed. The rows go with their event, and only their content can be removed before. */
@Repository
@RequiredArgsConstructor
public class ItemEventChangeRepository {
    private final JdbcClient jdbc;

    /** Once, in the transaction that recorded the event. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void insert(long workspaceId, UUID eventId, List<ItemEventChange> changes) {
        if (changes.isEmpty()) return;
        jdbc.sql("""
                INSERT INTO item_event_change(workspace_id, event_id, n, field, side, value, user_id, item_id)
                SELECT ?, ?, c.n, c.field, c.side, c.value, c.user_id, c.item_id
                FROM unnest(?, ?, ?, ?, ?) WITH ORDINALITY AS c(field, side, value, user_id, item_id, n)
                """)
                .params(
                        workspaceId,
                        eventId,
                        array("text", changes, ItemEventChange::field),
                        array("text", changes, change -> change.side().name()),
                        array("text", changes, ItemEventChange::value),
                        array("bigint", changes, ItemEventChange::userId),
                        array("bigint", changes, ItemEventChange::itemId))
                .update();
    }

    private static SqlArrayValue array(
            String type, List<ItemEventChange> changes, Function<ItemEventChange, @Nullable Object> column) {
        return new SqlArrayValue(type, changes.stream().map(column).toArray());
    }
}
