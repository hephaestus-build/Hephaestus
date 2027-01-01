package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Route;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The publication retries transport. The item owns the decision and the references that a turn can use. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SessionDeliveries {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    record Input(
            long connection,
            @Nullable String version,
            Effect effect,
            @Nullable String message,
            @Nullable String parent,
            @Nullable String thread,
            @Nullable ItemParts.Address messageAddress,
            List<Finding> findings) {
        static Input of(Route route) {
            var event = route.source().event();
            return new Input(
                    route.source().cause().receiver().connectionId(),
                    event.version().orElse(null),
                    route.effect(),
                    event.message().orElse(null),
                    event.parent().orElse(null),
                    event.thread().orElse(null),
                    event.messageAddress().orElse(null),
                    route.findings().stream()
                            .sorted(Comparator.comparing(Finding::check)
                                    .thenComparing(Finding::finding)
                                    .thenComparing(Finding::version))
                            .toList());
        }
    }

    /** Re-read on retry. A withdrawn selection cannot deliver to the next connection of the same item. */
    public Optional<ObjectNode> load(SessionWoken wake) {
        var input = json.createObjectNode().put("kind", "wake").put("cause", wake.cause());
        if (!wake.routed()) return Optional.of(input.put("effect", "WAKE"));
        long item = Long.parseLong(wake.session().substring("shared:".length()));
        return jdbc.sql("""
                SELECT n.delivery,n.n FROM item_news n
                JOIN item i ON i.workspace_id=n.workspace_id AND i.id=n.item_id
                WHERE n.workspace_id=? AND n.item_id=? AND n.news_id=? AND n.delivery_id=?
                  AND i.removed_at IS NULL AND i.acting_connection_id=(n.delivery->>'connection')::bigint
                  AND n.decided_at IS NULL
                """)
                .params(wake.workspaceId(), item, wake.cause(), wake.id())
                .query((row, index) -> {
                    input.put("seen", row.getLong(2)).put("item", Long.toString(item));
                    var stored = Objects.requireNonNull(json.readValue(row.getString(1), Input.class));
                    input.put("effect", stored.effect().name());
                    if (stored.version() != null) input.put("version", stored.version());
                    if (stored.message() != null) input.put("message", stored.message());
                    var address = stored.messageAddress();
                    if (address != null) {
                        if (!address.item().equals(Long.toString(item)))
                            throw new SecurityException("Wrong message item");
                        input.put("messagePart", address.part())
                                .put("messageMember", address.member().orElseThrow())
                                .put("messageVersion", address.version().orElseThrow());
                    }
                    if (stored.parent() != null) input.put("parent", stored.parent());
                    if (stored.thread() != null) input.put("thread", stored.thread());
                    input.set("findings", json.valueToTree(stored.findings()));
                    return input;
                })
                .optional();
    }

    public Optional<String> question(
            long workspace, long item, long connection, UUID id, String message, String thread, String version) {
        return jdbc.sql("""
            SELECT news_id FROM item_news WHERE workspace_id=? AND item_id=? AND delivery_id=?
            AND (delivery->>'connection')::bigint=? AND delivery->>'message'=? AND delivery->>'thread'=? AND delivery->>'version'=?
            AND delivery->>'effect' IN ('TURN','CLARIFY','RECHECK') AND decided_at IS NULL FOR UPDATE
            """)
                .params(workspace, item, id, connection, message, thread, version)
                .query(String.class)
                .optional();
    }

    /** The Review holds the item and its question while admitting the request. */
    public boolean holdsObjection(SessionWoken wake, long item) {
        return jdbc.sql("""
            SELECT n.news_id FROM item_news n JOIN item i ON i.workspace_id=n.workspace_id AND i.id=n.item_id
            WHERE n.workspace_id=? AND n.item_id=? AND n.delivery_id=? AND n.news_id=?
             AND n.delivery->>'effect'='RECHECK' AND n.decided_at IS NULL
             AND i.acting_connection_id=(n.delivery->>'connection')::bigint AND i.removed_at IS NULL
             FOR UPDATE OF n FOR SHARE OF i
            """)
                .params(wake.workspaceId(), item, wake.id(), wake.cause())
                .query(String.class)
                .optional()
                .isPresent();
    }

    boolean answering(long workspace, long item, long connection, UUID delivery, String cause) {
        return jdbc.sql("""
            SELECT EXISTS (SELECT FROM item_news n JOIN item i ON i.workspace_id=n.workspace_id AND i.id=n.item_id
             WHERE n.workspace_id=? AND n.item_id=? AND n.delivery_id=? AND n.news_id=?
             AND n.decided_at IS NULL AND (n.delivery->>'connection')::bigint=?
             AND i.acting_connection_id=? AND i.removed_at IS NULL)
            """)
                .params(workspace, item, delivery, cause, connection, connection)
                .query(Boolean.class)
                .single();
    }

    public boolean decided(long workspace, long item, UUID id, Instant at) {
        return jdbc.sql("""
                UPDATE item_news SET decided_at=coalesce(decided_at,?)
                 WHERE workspace_id=? AND item_id=? AND delivery_id=?
                """).params(Timestamp.from(at), workspace, item, id).update() == 1;
    }
}
