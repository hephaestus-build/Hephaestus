package de.tum.cit.aet.hephaestus.context.entities.events;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.Side;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * What happened to an item, as Hephaestus recorded it. The caller checks that its reader can open the item, and each
 * part and item that an event names.
 */
@Repository
@RequiredArgsConstructor
public class ItemHistory {
    /** The newest events of one question. A question with an earlier end finds the older ones. */
    private static final int MOST = 1_000;

    private final JdbcClient jdbc;
    private final IntegrationManifestRegistry manifests;
    private final ItemEventLedgerProperties timing;
    private final Clock clock;

    /** @param since from when on the events are followed. An older event can be here, and others of its time are not */
    public record Recorded(Instant since, List<Event> events) {
        public Recorded {
            events = List.copyOf(events);
        }
    }

    public record Person(PersonIdentity identity, Optional<String> name) {}

    /**
     * @param name the common name of the event
     * @param version the version of the item at the event, if it is known
     * @param occurredAt as the tool dates the event, if it does
     */
    public record Event(
            String name,
            String label,
            Optional<Address> part,
            Optional<String> version,
            Optional<Instant> occurredAt,
            Instant recordedAt,
            Optional<Person> by,
            Optional<Person> onBehalfOf,
            List<Change> changes) {
        public Event {
            changes = List.copyOf(changes);
        }

        public Set<PersonIdentity> people() {
            return Stream.concat(
                            Stream.of(by, onBehalfOf).flatMap(Optional::stream),
                            changes.stream().flatMap(change -> change.person().stream()))
                    .map(Person::identity)
                    .collect(Collectors.toUnmodifiableSet());
        }

        /** The part that the event is about, and each other item that it names. */
        public Set<Address> names() {
            return Stream.concat(part.stream(), changes.stream().flatMap(change -> change.item().stream()))
                    .collect(Collectors.toUnmodifiableSet());
        }
    }

    /** One side of a changed field. Without a value, a person and an item, Hephaestus does not hold this side. */
    public record Change(
            String field, Side side, Optional<String> value, Optional<Person> person, Optional<Address> item) {}

    private record Row(
            UUID id,
            String name,
            @Nullable String partType,
            @Nullable String partKey,
            @Nullable String version,
            @Nullable Instant occurredAt,
            Instant recordedAt,
            Optional<Person> by,
            Optional<Person> onBehalfOf) {}

    private record ChangeRow(UUID event, Change change) {}

    /**
     * The newest events first. Empty if the connection does not have the item.
     *
     * @param root an item, the parts of one type or one part. Its version selects nothing
     */
    @Transactional(readOnly = true)
    public Optional<Recorded> find(
            long workspaceId, long connectionId, Address root, @Nullable Instant after, @Nullable Instant before) {
        long item = Long.parseLong(root.item());
        var followed = jdbc.sql("""
                SELECT followed_since FROM item_connection WHERE workspace_id=? AND connection_id=? AND item_id=?
                """)
                .params(workspaceId, connectionId, item)
                .query((row, index) -> Objects.requireNonNull(at(row, "followed_since")))
                .optional();
        if (followed.isEmpty()) return Optional.empty();
        // An event that no Review refers to is deleted after this time.
        var kept = clock.instant().minus(timing.historyFor());
        var since = followed.get().isAfter(kept) ? followed.get() : kept;
        var declared = declared(root.kind());
        var rows =
                declared.isEmpty() ? List.<Row>of() : rows(workspaceId, item, root, declared.keySet(), after, before);
        var changes = rows.isEmpty() ? Map.<UUID, List<ChangeRow>>of() : changes(workspaceId, rows);
        var whole = Address.item(root.kind(), root.item());
        var events = new ArrayList<Event>();
        for (var row : rows) {
            var type = Optional.ofNullable(row.partType()).flatMap(PartType::find);
            // Nobody can check the access to a part of a type that this version does not know.
            if (row.partType() != null && type.isEmpty()) continue;
            events.add(new Event(
                    row.name(),
                    Objects.requireNonNull(declared.get(row.name())).label(),
                    type.map(part -> whole.part(part, Objects.requireNonNull(row.partKey()))),
                    Optional.ofNullable(row.version()),
                    Optional.ofNullable(row.occurredAt()),
                    row.recordedAt(),
                    row.by(),
                    row.onBehalfOf(),
                    changes.getOrDefault(row.id(), List.of()).stream()
                            .map(ChangeRow::change)
                            .toList()));
        }
        return Optional.of(new Recorded(since, events));
    }

    /** A record of Hephaestus that no tool reports has no known fact, or it is about another item. */
    private Map<String, EventUse> declared(String kind) {
        return manifests.kind(new ItemKind(kind)).stream()
                .flatMap(declared -> declared.events().entrySet().stream())
                .filter(event -> !event.getKey().ours())
                .collect(Collectors.toUnmodifiableMap(event -> event.getKey().wire(), Map.Entry::getValue));
    }

    private List<Row> rows(
            long workspaceId,
            long item,
            Address root,
            Set<String> names,
            @Nullable Instant after,
            @Nullable Instant before) {
        return jdbc.sql("""
                SELECT e.id,e.name,e.part_type,e.part_key,e.item_version,e.occurred_at,e.recorded_at,
                    a.server_id AS by_server,a.provider_user_key AS by_key,a.provider_team_id AS by_team,
                    coalesce(nullif(btrim(a.name),''),nullif(btrim(a.login),'')) AS by_name,
                    b.server_id AS behalf_server,b.provider_user_key AS behalf_key,b.provider_team_id AS behalf_team,
                    coalesce(nullif(btrim(b.name),''),nullif(btrim(b.login),'')) AS behalf_name
                FROM item_event e
                LEFT JOIN provider_user a ON a.id=e.actor_user_id
                LEFT JOIN provider_user b ON b.id=e.on_behalf_of_user_id
                WHERE e.workspace_id=:workspace AND e.item_id=:item AND e.name = ANY(:names)
                    AND e.stop_reason IS DISTINCT FROM 'DUPLICATE_VERSION'
                    AND (CAST(:part AS text) IS NULL OR (e.part_type=:part
                        AND (CAST(:key AS text) IS NULL OR e.part_key=:key)))
                    AND (CAST(:after AS timestamptz) IS NULL OR coalesce(e.occurred_at,e.recorded_at) > :after)
                    AND (CAST(:before AS timestamptz) IS NULL OR coalesce(e.occurred_at,e.recorded_at) < :before)
                ORDER BY coalesce(e.occurred_at,e.recorded_at) DESC,e.recorded_at DESC,e.id LIMIT :most
                """)
                .param("workspace", workspaceId)
                .param("item", item)
                .param("names", new SqlArrayValue("text", names.toArray()))
                .param("part", root.partType().map(PartType::wire).orElse(null))
                .param("key", root.partKey().orElse(null))
                .param("after", utc(after))
                .param("before", utc(before))
                .param("most", MOST)
                .query((row, index) -> new Row(
                        row.getObject("id", UUID.class),
                        row.getString("name"),
                        row.getString("part_type"),
                        row.getString("part_key"),
                        row.getString("item_version"),
                        at(row, "occurred_at"),
                        Objects.requireNonNull(at(row, "recorded_at")),
                        person(row, "by"),
                        person(row, "behalf")))
                .list();
    }

    private Map<UUID, List<ChangeRow>> changes(long workspaceId, List<Row> events) {
        return jdbc
                .sql("""
                SELECT c.event_id,c.field,c.side,c.value,i.id AS item_id,i.kind,
                    u.server_id AS who_server,u.provider_user_key AS who_key,u.provider_team_id AS who_team,
                    coalesce(nullif(btrim(u.name),''),nullif(btrim(u.login),'')) AS who_name
                FROM item_event_change c
                LEFT JOIN provider_user u ON u.id=c.user_id
                LEFT JOIN item i ON i.workspace_id=c.workspace_id AND i.id=c.item_id AND i.removed_at IS NULL
                WHERE c.workspace_id=:workspace AND c.event_id = ANY(:events)
                ORDER BY c.event_id,c.n
                """)
                .param("workspace", workspaceId)
                .param(
                        "events",
                        new SqlArrayValue("uuid", events.stream().map(Row::id).toArray()))
                .query((row, index) -> {
                    String kind = row.getString("kind");
                    return new ChangeRow(
                            row.getObject("event_id", UUID.class),
                            new Change(
                                    row.getString("field"),
                                    Side.valueOf(row.getString("side")),
                                    Optional.ofNullable(row.getString("value")),
                                    person(row, "who"),
                                    kind == null
                                            ? Optional.empty()
                                            : Optional.of(Address.item(kind, string(row, "item_id")))));
                })
                .list()
                .stream()
                .collect(Collectors.groupingBy(ChangeRow::event));
    }

    private static Optional<Person> person(ResultSet row, String column) throws SQLException {
        String subject = row.getString(column + "_key");
        if (subject == null) return Optional.empty();
        return Optional.of(new Person(
                PersonIdentity.of(row.getLong(column + "_server"), subject, string(row, column + "_team")),
                Optional.ofNullable(row.getString(column + "_name"))));
    }

    private static String string(ResultSet row, String column) throws SQLException {
        return Objects.requireNonNull(row.getString(column));
    }

    private static @Nullable Instant at(ResultSet row, String column) throws SQLException {
        var time = row.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    private static @Nullable OffsetDateTime utc(@Nullable Instant time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
