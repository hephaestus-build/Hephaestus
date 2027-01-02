package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/** Compare the registered declarations with PostgreSQL, including tables with no Java entity. */
public record IntegrationSchema(JdbcTemplate jdbc) {
    private static final Pattern VALUES = Pattern.compile("=ANYARRAY\\['[a-zA-Z0-9_-]+'(,'[a-zA-Z0-9_-]+')*\\]");

    void checkTables(List<ProviderTable> tables) {
        var names = tables.stream().map(ProviderTable::name).toList();
        // No tool owns reviews. Its module registers its own stores, and ReviewsDataOwnerTest lists them.
        var actual =
                jdbc.queryForList("""
            SELECT n.nspname||'.'||c.relname FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
            WHERE c.relkind IN ('r','p') AND NOT c.relispartition AND n.oid IN
            """ + OwnSchemas.OIDS + " AND n.nspname NOT IN ('public', 'reviews')", String.class);
        assertThat(names)
                .as("Declare each integration table exactly once for export and erasure")
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(actual);
        tables.forEach(this::checkOwner);
    }

    private void checkOwner(ProviderTable table) {
        var key = jdbc.queryForList("""
                SELECT a.attname FROM pg_constraint k CROSS JOIN LATERAL unnest(k.conkey) WITH ORDINALITY AS col(num, pos)
                JOIN pg_attribute a ON a.attrelid=k.conrelid AND a.attnum=col.num
                WHERE k.conrelid=to_regclass(?) AND k.contype='p' ORDER BY col.pos
                """, String.class, table.name());
        assertThat(key).as("Primary key of " + table.name()).containsExactlyElementsOf(table.key());
        var present = jdbc.queryForList("""
                SELECT attname FROM pg_attribute WHERE attrelid=to_regclass(?) AND attnum>0 AND NOT attisdropped
                """, String.class, table.name());
        assertThat(present).as("Owner of " + table.name()).containsAll(table.ownerColumns());
    }

    void checkColumns(IntegrationTable table) {
        String name = table.table();
        var required = new TreeSet<String>();
        var person = new TreeSet<String>();
        var present = new TreeSet<String>();
        jdbc.query(
                """
                SELECT a.attname, a.atttypid::regtype::text,
                    a.attidentity<>'' AND EXISTS (SELECT FROM pg_constraint k WHERE k.conrelid=a.attrelid
                        AND k.contype IN ('p','u') AND k.conkey=ARRAY[a.attnum]),
                    EXISTS (SELECT FROM pg_constraint k WHERE k.conrelid=a.attrelid AND k.contype='f'
                        AND a.attnum=ANY(k.conkey)),
                    EXISTS (SELECT FROM pg_constraint k WHERE k.conrelid=a.attrelid AND k.contype='f'
                        AND a.attnum=ANY(k.conkey) AND k.confrelid IN
                           ('public.identity'::regclass,'public.account'::regclass,'public.provider_user'::regclass)),
                    ARRAY(SELECT pg_get_expr(k.conbin,k.conrelid) FROM pg_constraint k WHERE k.conrelid=a.attrelid
                        AND k.contype='c' AND k.conkey=ARRAY[a.attnum])
                FROM pg_attribute a WHERE a.attrelid=to_regclass(?) AND a.attnum>0 AND NOT a.attisdropped
                """,
                row -> {
                    String column = Objects.requireNonNull(row.getString(1));
                    String type = Objects.requireNonNull(row.getString(2));
                    present.add(column);
                    if (row.getBoolean(5) || column.endsWith("_subject")) person.add(name + "." + column);
                    else if (row.getBoolean(3)
                            || row.getBoolean(4)
                            || type.equals("boolean")
                            || type.equals("date")
                            || type.startsWith("timestamp ")) return;
                    else if (type.equals("text") || type.equals("character varying")) {
                        for (String check : (String[])
                                Objects.requireNonNull(row.getArray(6)).getArray()) {
                            var text = check.replaceAll("::character varying|::text(\\[\\])?|[()\\s]", "");
                            if (text.startsWith(column)
                                    && VALUES.matcher(text.substring(column.length()))
                                            .matches()) return;
                        }
                    }
                    required.add(column);
                },
                name);
        var claimed = new ArrayList<String>();
        for (var part : table.parts()) {
            claimed.addAll(part.columns());
            if (part instanceof IntegrationRows.Role role && table.owner() == IntegrationTable.Owner.LINK)
                claimed.addAll(role.disclosed());
        }
        assertThat(claimed).as(name).doesNotHaveDuplicates().isSubsetOf(present).containsAll(required);
        assertThat(table.erasedColumns()).as("Person references in " + name).containsAll(person);
        checkOwner(table.physical());
        if (table.owner() == IntegrationTable.Owner.LINK
                || (table.owner() == IntegrationTable.Owner.CHILD
                        && table.physical()
                                .ownerColumns()
                                .equals(ProviderTable.connection(name).ownerColumns())))
            assertThat(jdbc.queryForObject(
                            """
                SELECT EXISTS (SELECT FROM pg_constraint k JOIN pg_class p ON p.oid=k.confrelid
                    JOIN pg_class c ON c.oid=k.conrelid WHERE k.conrelid=to_regclass(?) AND k.contype='f'
                      AND k.confdeltype='c'
                      -- The row of an item in a connection goes with the connection.
                      AND (p.relnamespace=c.relnamespace OR p.oid='public.item_connection'::regclass OR
                        (? AND p.oid='public.connection'::regclass AND cardinality(k.conkey)=2 AND NOT EXISTS (
                          SELECT FROM pg_constraint n JOIN pg_class native ON native.oid=n.confrelid
                          WHERE n.conrelid=c.oid AND n.contype='f' AND native.relnamespace=c.relnamespace)))
                      AND (SELECT array_agg(a.attname::text) FROM pg_attribute a
                        WHERE a.attrelid=c.oid AND a.attnum=ANY(k.conkey)) @> string_to_array(?, ','))
                """,
                            Boolean.class,
                            name,
                            table.owner() == IntegrationTable.Owner.LINK,
                            String.join(",", table.physical().ownerColumns())))
                    .as("Parent cascade for " + name)
                    .isTrue();
        if (table.owner() == IntegrationTable.Owner.LINK)
            assertThat(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM pg_constraint k JOIN pg_attribute a
                  ON k.conrelid=a.attrelid AND k.conkey=ARRAY[a.attnum]
                  WHERE a.attrelid=to_regclass(?) AND k.contype='f' AND a.attname='identity_id'
                    AND k.confrelid='public.identity'::regclass AND k.confdeltype='c')
                """, Boolean.class, name))
                    .as("Identity cascade for " + name)
                    .isTrue();
    }

    public record Policy(
            String command,
            @Nullable String using,
            @Nullable String check) {}

    public void assertPolicies(String table, List<Policy> expected) {
        assertThat(jdbc.query(
                        """
                        SELECT CASE WHEN c.relrowsecurity AND NOT c.relforcerowsecurity
                                        AND p.polroles = ARRAY['hephaestus_app'::regrole::oid]
                                    THEN (CASE WHEN p.polpermissive THEN '' ELSE 'restrictive ' END) || p.polcmd::text
                                    ELSE 'unenforced' END AS command,
                               regexp_replace(pg_get_expr(p.polqual, c.oid), '\\s+', ' ', 'g') AS qual,
                               regexp_replace(pg_get_expr(p.polwithcheck, c.oid), '\\s+', ' ', 'g') AS check_expression
                        FROM pg_class c JOIN pg_policy p ON p.polrelid = c.oid
                        WHERE c.oid = to_regclass(?)
                          -- OrganizationPolicyDatabaseTest checks the additional organization boundary.
                          AND NOT (p.polname = 'organization_scope' AND NOT p.polpermissive)
                        """,
                        (row, number) -> new Policy(
                                Objects.requireNonNull(row.getString("command")),
                                unwrapped(row.getString("qual")),
                                unwrapped(row.getString("check_expression"))),
                        table))
                .as("%s owner policy", table)
                .containsExactlyInAnyOrderElementsOf(expected);
    }

    /** A policy calls its function in a subquery, once for the statement. OrganizationPolicyDatabaseTest requires it. */
    private static @Nullable String unwrapped(@Nullable String condition) {
        return condition == null ? null : condition.replaceAll("\\( SELECT ([a-z_]+)\\(\\) AS \\1\\)", "$1()");
    }

    public void checkPolicies(IntegrationTable table, String tool) {
        boolean person = table.parts().stream().anyMatch(IntegrationRows.Role.class::isInstance);
        checkPolicies(
                table, tool, "(workspace_id = " + (person ? "workspace_or_person()" : "required_workspace()") + ")");
    }

    public void checkPolicies(IntegrationTable table, String tool, String workspace) {
        var expected = new ArrayList<Policy>();
        expected.add(new Policy("*", workspace, workspace));
        for (var part : table.parts()) {
            if (!(part instanceof IntegrationRows.Role role)) continue;
            String column = role.columns().getFirst();
            boolean link = column.equals("identity_id");
            String name = table.table().substring(table.table().indexOf('.') + 1);
            String source = " FROM tool_person_subjects('" + tool + "'::text"
                    + (link ? ", " + name + ".identity_id" : "")
                    + ") s(workspace_id, connection_id, subject, identity_id, server_id, team_id)";
            String value = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT atttypid='varchar'::regtype FROM pg_attribute WHERE attrelid=to_regclass(?) AND attname=?
                """, Boolean.class, table.table(), column))
                    ? "(" + column + ")::text"
                    : column;
            String match =
                    "((workspace_id, connection_id, " + value + ") IN ( SELECT s.workspace_id, s.connection_id, s."
                            + (link ? "identity_id" : "subject") + source + "))";
            if (link) {
                match = "(" + match
                        + " OR ((identity_id = (NULLIF(current_setting('hephaestus.unlink_identity'::text, true),"
                        + " ''::text))::bigint) AND (current_owner_workspace() IS NULL) AND (EXISTS ( SELECT FROM"
                        + " identity i WHERE ((i.id = "
                        + name + ".identity_id) AND (i.disabled_at IS NOT NULL))))))";
            }
            if (role.delete()) {
                expected.add(new Policy("r", match, null));
                expected.add(new Policy("d", match, null));
            } else {
                String keys =
                        "((workspace_id, connection_id, (id)::text) IN ( SELECT s.workspace_id, s.connection_id, s.id FROM"
                                + " tool_person_rows('"
                                + table.table() + "'::regclass, '" + column + "'::name, '" + tool
                                + "'::text) s(workspace_id, connection_id, id)))";
                expected.add(new Policy("r", keys, null));
                expected.add(new Policy(
                        "w",
                        match,
                        "((" + column
                                + " IS NULL) AND ((workspace_id, connection_id) IN ( SELECT s.workspace_id,"
                                + " s.connection_id"
                                + source + ")))"));
            }
        }
        assertPolicies(table.table(), expected);
    }
}
