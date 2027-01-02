package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog.Store;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.function.SingletonSupplier;
import tools.jackson.databind.JsonNode;

/** Personal data operations on integration rows for the admitted person. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class IntegrationRows {
    private final NamedParameterJdbcTemplate jdbc;
    private final Stores stores;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;

    // Preparation runs between admission and the individual erasure transactions.
    private void prepare(Store store, PersonDataSelection selection, PersonScope scope) {
        transactions.executeWithoutResult(status -> {
            owners.ofPerson(scope.accountId(), scope.identities());
            store.prepareErasure(selection, scope);
        });
    }

    public IntegrationTable linked(String table, String... disclosed) {
        return linked(table, List.of(), disclosed);
    }

    /** A link can contain private columns, such as a credential. Delete them with the link, never disclose them. */
    public IntegrationTable linked(String table, List<String> internal, String... disclosed) {
        var columns = new ArrayList<String>();
        columns.add("identity_id");
        columns.addAll(internal);
        if (internal.stream().anyMatch(List.of(disclosed)::contains))
            throw new IllegalArgumentException("Cannot disclose private link fields in " + table);
        return new IntegrationTable(
                table,
                IntegrationTable.Owner.LINK,
                List.of(new Role(table, Kind.LINK, List.copyOf(columns), List.of(disclosed))));
    }

    public Role author(String step, String subject, String... words) {
        return person(step, Kind.AUTHOR, subject, words);
    }

    /** A second role, such as a resolver, has no right to the author's words. */
    public Role role(String step, String subject, String... words) {
        return person(step, Kind.SECONDARY, subject, words);
    }

    public Role participant(String step, String subject) {
        return person(step, Kind.PARTICIPANT, subject);
    }

    private Role person(String step, Kind kind, String subject, String... words) {
        if (!subject.endsWith("_subject")) throw new IllegalArgumentException(subject);
        var columns = new ArrayList<String>();
        columns.add(subject);
        columns.addAll(List.of(words));
        return new Role(step, kind, List.copyOf(columns), List.of());
    }

    private enum Kind {
        AUTHOR,
        SECONDARY,
        PARTICIPANT,
        LINK
    }

    public final class Role implements IntegrationTable.Part {
        private final String step;
        private final Kind kind;
        private final List<String> columns;
        private final List<String> disclosed;

        private Role(String step, Kind kind, List<String> columns, List<String> disclosed) {
            if (step.isBlank()) throw new IllegalArgumentException("A role needs a receipt name");
            this.step = step;
            this.kind = kind;
            this.columns = columns;
            this.disclosed = disclosed;
            disclosed.forEach(IntegrationTable::check);
        }

        public Role disclose(String reason, String... extra) {
            if (reason.isBlank() || !disclosed.isEmpty())
                throw new IllegalArgumentException("Explain the extra fields once");
            return new Role(step, kind, columns, List.of(extra));
        }

        @Override
        public List<String> columns() {
            return columns;
        }

        List<String> disclosed() {
            return disclosed;
        }

        boolean delete() {
            return kind == Kind.LINK || kind == Kind.PARTICIPANT;
        }

        Store store(IntegrationTable table) {
            // Registration needs the receipt name even when the API generator has no PostgreSQL database.
            var rows = SingletonSupplier.of(() -> selectedRows(table));
            return new Store() {
                @Override
                public String store() {
                    return step;
                }

                @Override
                public PersonDataSelection select(PersonScope scope) {
                    return rows.obtain().select(scope);
                }

                @Override
                public void prepareErasure(PersonDataSelection selection, PersonScope scope) {
                    prepare(rows.obtain(), selection, scope);
                }

                @Override
                public List<JsonNode> export(PersonDataSelection selection, PersonScope scope) {
                    return rows.obtain().export(selection, scope);
                }

                @Override
                public long erase(PersonDataSelection selection, PersonScope scope) {
                    return rows.obtain().erase(selection, scope);
                }
            };
        }

        private Store selectedRows(IntegrationTable table) {
            var fields = new LinkedHashSet<>(disclosed);
            if (kind != Kind.LINK) fields.addAll(columns);
            if (kind == Kind.AUTHOR) {
                for (var part : table.parts())
                    if (part instanceof IntegrationTable.Fields group && group.shared()) fields.addAll(group.columns());
            }
            var erased = table.erasedColumns();
            var types = Objects.requireNonNull(jdbc.query("""
                SELECT attname, atttypid IN ('timestamptz'::regtype,'timestamp'::regtype,'date'::regtype),
                       atttypid IN ('smallint'::regtype,'integer'::regtype,'bigint'::regtype)
                FROM pg_attribute WHERE attrelid=to_regclass(:table)
                  AND attnum>0 AND NOT attisdropped ORDER BY attnum
                """, Map.of("table", table.table()), rs -> {
                var names = new HashMap<String, Boolean>();
                while (rs.next()) {
                    String name = Objects.requireNonNull(rs.getString(1));
                    names.put(name, rs.getBoolean(3));
                    // A timestamp owned by a different role, such as the choice of an answer, belongs only to it.
                    if (rs.getBoolean(2) && kind != Kind.SECONDARY && !erased.contains(table.table() + "." + name))
                        fields.add(name);
                }
                return names;
            }));
            if (fields.isEmpty() || !types.keySet().containsAll(fields))
                throw new IllegalArgumentException("Unknown export fields in " + table.table());
            for (var field : fields) {
                IntegrationTable.check(field);
                if (!columns.contains(field) && erased.contains(table.table() + "." + field))
                    throw new IllegalArgumentException("Another person's field: " + field);
            }
            String redact = delete()
                    ? ""
                    : columns.stream().map(c -> "\"" + c + "\"=NULL").collect(Collectors.joining(","))
                            + (Boolean.TRUE.equals(types.get("version")) ? ",version=version+1" : "");
            String keys = table.owner() == IntegrationTable.Owner.CHILD ? "workspace_id,connection_id,id" : "id";
            return stores.connectionRows(
                    step, table.table(), columns.getFirst(), kind == Kind.LINK, String.join(",", fields), keys, redact);
        }
    }

    /** Connections selects the matching workspace, connection and subject at each export or erasure. */
    public interface Stores {
        Store connectionRows(
                String step, String table, String column, boolean link, String fields, String keys, String redact);
    }
}
