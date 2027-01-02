package de.tum.cit.aet.hephaestus.context.entities.items;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.Words;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTables;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure.Request;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.function.SingletonSupplier;
import tools.jackson.databind.ObjectMapper;

/**
 * The words of a person in the tables of every connected tool, as their {@link IntegrationTable} declares them. They
 * only tell the other stores what to look for. The erasure of each table clears the person's own rows after the search,
 * and a row by another person repeats what that person published in the tool, where the next sync reads it again.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@WorkspaceAgnostic("A repository belongs to no workspace, so each query selects the workspaces that use it")
class IntegrationText implements TextErasure.Store {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final OwnerScope owners;
    private final ActorPlaces places;
    private final PersonDataRows rows;
    private final Map<String, IntegrationTable> tables;
    private final SingletonSupplier<List<Source>> sources = SingletonSupplier.of(this::sources);

    IntegrationText(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            OwnerScope owners,
            ActorPlaces places,
            PersonDataRows rows,
            List<IntegrationTables> integrations) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.owners = owners;
        this.places = places;
        this.rows = rows;
        tables = integrations.stream()
                .flatMap(integration -> integration.tables().stream())
                .collect(Collectors.toMap(IntegrationTable::table, table -> table));
    }

    private record Source(Words words, int columns, String query) {}

    private record Parent(String table, String column) {}

    @Override
    public Set<String> tables() {
        return tables.values().stream()
                .filter(table -> !table.erasedColumns().isEmpty())
                .map(IntegrationTable::table)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional(readOnly = true)
    public void collect(Request request, Consumer<String> words) {
        var person = request.person();
        owners.ofPerson(person.accountId(), person.identities());
        for (var source : sources.obtain()) {
            var keys = rows.select(source.words().step(), person).rows().stream()
                    .map(RowKey::columns)
                    .toList();
            if (keys.isEmpty()) continue;
            var parameters = Map.of("workspace", request.workspaceId(), "keys", mapper.writeValueAsString(keys));
            // The person selects the rows, and the tables open only for the workspace that is searched.
            places.inOwnWorkspaces(
                    List.of(request.workspaceId()),
                    workspace -> jdbc.query(source.query(), parameters, row -> {
                        boolean sentences = false;
                        for (int column = 1; column <= source.columns(); column++) {
                            String value = row.getString(column);
                            // An address, a branch or a login is no sentence. A copy that links the work does not
                            // quote it.
                            if (value == null || value.strip().chars().noneMatch(Character::isWhitespace)) continue;
                            words.accept(value);
                            sentences = true;
                        }
                        // The person took part in this workspace, so the other stores look for their name.
                        if (!sentences) words.accept("");
                    }));
        }
    }

    @Override
    public long replace(Request request, UnaryOperator<String> redact) {
        return 0;
    }

    private List<Source> sources() {
        var sources = new ArrayList<Source>();
        for (var table : tables.values()) {
            if (table.words().isEmpty()) continue;
            var types = types(table.table());
            for (var words : table.words()) {
                var text = words.columns().stream()
                        .filter(column -> !column.endsWith("_subject") && Boolean.TRUE.equals(types.get(column)))
                        .toList();
                if (text.isEmpty()) continue;
                sources.add(new Source(words, text.size(), """
                        SELECT %s FROM %s t
                        JOIN jsonb_populate_recordset(NULL::%s, CAST(:keys AS jsonb)) k ON %s
                        WHERE %s""".formatted(
                        text.stream().map(column -> "t." + quoted(column)).collect(Collectors.joining(",")),
                        quoted(table.table()),
                        quoted(table.table()),
                        table.physical().key().stream()
                                .map(key -> "t.%1$s=k.%1$s".formatted(quoted(key)))
                                .collect(Collectors.joining(" AND ")),
                        usedBy(table, "t"))));
            }
        }
        return List.copyOf(sources);
    }

    /** The condition that the workspace uses this row, directly or through the rows that own it. */
    private String usedBy(IntegrationTable table, String alias) {
        if (types(table.table()).containsKey("workspace_id")) return alias + ".workspace_id=:workspace";
        var next = alias + "_";
        var ways = new ArrayList<String>();
        table.selection()
                .ifPresent(selection -> ways.add(
                        "EXISTS (SELECT 1 FROM %1$s %2$s WHERE %2$s.workspace_id=:workspace AND (%2$s.server_id,%2$s.native_id)=(%3$s.server_id,%3$s.native_id))"
                                .formatted(quoted(selection), next, alias)));
        var parents = parents(table.table());
        for (var column : table.physical().ownerColumns()) {
            var parent = parents.get(column);
            if (parent == null) continue;
            var owner = Objects.requireNonNull(tables.get(parent.table()));
            ways.add("EXISTS (SELECT 1 FROM %s %s WHERE %s.%s=%s.%s AND %s)"
                    .formatted(
                            quoted(owner.table()),
                            next,
                            next,
                            quoted(parent.column()),
                            alias,
                            quoted(column),
                            usedBy(owner, next)));
        }
        if (ways.isEmpty()) throw new IllegalStateException("No workspace reaches the rows of " + table.table());
        return "(" + String.join(" OR ", ways) + ")";
    }

    /** Each column of the table, and whether it holds text. */
    private Map<String, Boolean> types(String table) {
        var types = new HashMap<String, Boolean>();
        jdbc.query("""
                SELECT attname, atttypid IN ('text'::regtype,'varchar'::regtype) FROM pg_attribute
                WHERE attrelid=to_regclass(:table) AND attnum>0 AND NOT attisdropped
                """, Map.of("table", quoted(table)), row -> {
            types.put(Objects.requireNonNull(row.getString(1)), row.getBoolean(2));
        });
        return types;
    }

    private Map<String, Parent> parents(String table) {
        var parents = new HashMap<String, Parent>();
        jdbc.query("""
                SELECT own.attname, space.nspname || '.' || target.relname, other.attname
                FROM pg_constraint link
                CROSS JOIN LATERAL unnest(link.conkey, link.confkey) AS pair(own, other)
                JOIN pg_attribute own ON (own.attrelid,own.attnum)=(link.conrelid,pair.own)
                JOIN pg_attribute other ON (other.attrelid,other.attnum)=(link.confrelid,pair.other)
                JOIN pg_class target ON target.oid=link.confrelid
                JOIN pg_namespace space ON space.oid=target.relnamespace
                WHERE link.contype='f' AND link.conrelid=to_regclass(:table)
                """, Map.of("table", quoted(table)), row -> {
            var parent = new Parent(Objects.requireNonNull(row.getString(2)), Objects.requireNonNull(row.getString(3)));
            // A column can also be part of a link to the connection or the server.
            if (tables.containsKey(parent.table())) parents.put(Objects.requireNonNull(row.getString(1)), parent);
        });
        return parents;
    }

    private static String quoted(String name) {
        return "\"" + name.replace(".", "\".\"") + "\"";
    }
}
