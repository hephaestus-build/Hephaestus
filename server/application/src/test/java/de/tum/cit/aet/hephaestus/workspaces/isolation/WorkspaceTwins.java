package de.tum.cit.aet.hephaestus.workspaces.isolation;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Makes one workspace from another, row by row: each row that the seed of the first workspace added is written again
 * with ids and texts of its own. Thus every kind of object that the seed creates has a twin, also a kind that a later
 * change adds. The names of the stores come from the database, so there is no list of tables to keep.
 *
 * <p>It connects as the superuser: the application role sees only what row security lets it see, and the comparison
 * must see a change that row security hides.
 */
final class WorkspaceTwins implements AutoCloseable {
    /** The word in the texts and names of the first workspace. */
    static final String MARKER = "amberlynx";

    /** The word in the texts and names of its twin. */
    static final String TWIN_MARKER = "cobaltowl";

    private static final String UNKNOWN_MARKER = "zincheron";

    /** Ids from here on are recognizable in any text. The seed's rows take theirs from this number. */
    private static final long FIRST_ID = 5_000_000_000L;

    private static final String LARGEST_ID = Long.toString(Long.MAX_VALUE - 10_000_000_000L);

    private static final long TWIN_SHIFT = 1_000_000_000L;
    private static final long UNKNOWN_SHIFT = 2_000_000_000L;

    /** A digest that must differ between the workspaces, where a column takes nothing but hex digits. */
    static final String HASH = "a".repeat(64);

    private static final Pattern TOKEN = Pattern.compile(
            "\\p{XDigit}{8}(?:-\\p{XDigit}{4}){3}-\\p{XDigit}{12}"
                    + "|(?<![A-Za-z0-9])(?<!\\d\\.)\\d{10,19}(?![A-Za-z0-9])(?!\\.\\d)|" + HASH + "|" + MARKER,
            Pattern.CASE_INSENSITIVE);

    private static final Pattern WORKSPACE_ID = Pattern.compile("\"workspace_id\": (\\d+)");

    /** The copy of the database that a comparison and a restore read. */
    private static final String COPY = "route_sweep";

    private record Table(String name, List<String> columns) {}

    private final SingleConnectionDataSource connection;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final List<Table> tables;
    private final Map<String, Long> sequences = new TreeMap<>();

    /** The ids that existed before the seed: they belong to neither workspace. */
    private final Set<String> shared = new HashSet<>();

    private final Set<String> twinIds = new HashSet<>();
    private final Set<String> ownIds = new HashSet<>();
    private final Pattern caller;
    private long workspaceId;
    private Map<String, String> remembered = Map.of();
    private Map<String, Long> numbers = Map.of();

    /** @param caller the account that sends the requests. Its own records belong to no workspace. */
    WorkspaceTwins(long caller) {
        this.caller = Pattern.compile("\"(account_)?id\": " + caller + "[,}]");
        var database = PostgreSQLTestContainer.administrator();
        connection = new SingleConnectionDataSource(database.jdbcUrl(), database.username(), database.password(), true);
        jdbc = new JdbcTemplate(connection);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(connection));
        jdbc.execute("SET lock_timeout = '30s'");
        tables = tables();
    }

    private List<Table> tables() {
        Map<String, List<String>> columns = new TreeMap<>();
        jdbc.query(
                "SELECT c.relname, a.attname FROM pg_class c JOIN pg_attribute a ON a.attrelid = c.oid"
                        + " WHERE c.relnamespace = 'public'::regnamespace AND c.relkind IN ('r', 'p')"
                        + " AND NOT c.relispartition AND a.attnum > 0 AND NOT a.attisdropped AND a.attgenerated = ''"
                        + " AND c.relname NOT LIKE 'databasechangelog%' ORDER BY c.relname, a.attnum",
                row -> {
                    columns.computeIfAbsent(row.getString(1), name -> new ArrayList<>())
                            .add(row.getString(2));
                });
        return columns.entrySet().stream()
                .map(table -> new Table(table.getKey(), List.copyOf(table.getValue())))
                .toList();
    }

    /** Call it when the rows that both workspaces share exist, and before the first row of the first workspace. */
    void beforeSeed() {
        copyDatabase();
        for (Table table : tables)
            jdbc.query("SELECT to_jsonb(r)::text FROM public.\"%s\" r".formatted(table.name()), row -> {
                shared.addAll(ids(row.getString(1)));
            });
        sequences.putAll(numbers());
        for (String sequence : sequences.keySet())
            jdbc.queryForObject("SELECT setval(?::regclass, ?)", Long.class, sequence, FIRST_ID);
    }

    private Map<String, Long> numbers() {
        Map<String, Long> numbers = new TreeMap<>();
        jdbc.query(
                "SELECT schemaname || '.' || quote_ident(sequencename), coalesce(last_value, start_value)"
                        + " FROM pg_sequences WHERE schemaname = 'public'",
                row -> {
                    numbers.put(row.getString(1), row.getLong(2));
                });
        return numbers;
    }

    private void count(Map<String, Long> numbers) {
        numbers.forEach(
                (sequence, last) -> jdbc.queryForObject("SELECT setval(?::regclass, ?)", Long.class, sequence, last));
    }

    /** Writes the twin of every row that was added since {@link #beforeSeed}. */
    void createTwin(long firstWorkspace) {
        workspaceId = firstWorkspace;
        List<String> refused = new ArrayList<>();
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            for (Table table : tables) {
                String name = table.name();
                List<String> added = jdbc.query(
                        "SELECT to_jsonb(r)::text FROM public.\"%1$s\" r EXCEPT SELECT to_jsonb(r)::text FROM %2$s.\"%1$s\" r"
                                .formatted(name, COPY),
                        (row, number) -> row.getString(1));
                List<String> twins = new ArrayList<>();
                for (String row : added) {
                    String twin = translate(row, TWIN_MARKER, TWIN_SHIFT, shared);
                    // A row that names neither workspace, such as the caller's sign-in, stays the one row it is.
                    if (twin.equals(row)) continue;
                    ownIds.addAll(ids(row));
                    twinIds.addAll(ids(twin));
                    twins.add(twin);
                }
                String into = columns(table);
                for (String twin : twins) {
                    var before = status.createSavepoint();
                    try {
                        jdbc.update(
                                "INSERT INTO public.\"%1$s\" (%2$s) OVERRIDING SYSTEM VALUE SELECT %2$s FROM jsonb_populate_record(NULL::public.\"%1$s\", ?::jsonb)"
                                        .formatted(name, into),
                                twin);
                    } catch (RuntimeException e) {
                        status.rollbackToSavepoint(before);
                        refused.add(name + " " + twin + ": "
                                + NestedExceptionUtils.getMostSpecificCause(e).getMessage());
                    }
                }
            }
        });
        if (!refused.isEmpty())
            throw new IllegalStateException("The twins of these rows were refused:\n" + String.join("\n", refused));
        ownIds.removeAll(shared);
        twinIds.removeAll(shared);
        remember();
    }

    /** Takes the state of the database as the one that each request starts from. */
    void remember() {
        copyDatabase();
        remembered = digests();
        numbers = numbers();
    }

    /**
     * What a request changed.
     *
     * @param outside the changed rows that are neither the first workspace's nor the caller's own, by table. A row
     *     without a {@code workspace_id} is the first workspace's when it holds one of its ids or texts, or the id of a
     *     row that the same request changed there, and nothing of the twin
     * @param traces the new rows that hold an id or a text of the twin, or a value that the request asked for, by table
     */
    record Changes(boolean any, Map<String, List<String>> outside, Map<String, List<String>> traces) {}

    /**
     * Puts every changed table back to the remembered rows, and says what had changed.
     *
     * @param sent the values that the request asked for and that are not the first workspace's
     */
    Changes takeBack(Collection<String> sent) {
        var now = digests();
        List<Table> changed = tables.stream()
                .filter(table -> !Objects.equals(now.get(table.name()), remembered.get(table.name())))
                .toList();
        if (changed.isEmpty()) return new Changes(false, Map.of(), Map.of());
        Map<String, List<String>> rowsOf = new TreeMap<>();
        for (Table table : changed) rowsOf.put(table.name(), difference(table.name()));
        Set<String> written = rowsOf.values().stream()
                .flatMap(List::stream)
                .filter(this::ofFirstWorkspace)
                .flatMap(row -> ids(row).stream())
                .collect(Collectors.toSet());
        Map<String, List<String>> outside = new TreeMap<>();
        Map<String, List<String>> traces = new TreeMap<>();
        for (Table table : changed) {
            var rows = rowsOf.get(table.name());
            if (rows == null) continue;
            var others = rows.stream().filter(row -> !isOwn(row, written)).toList();
            if (!others.isEmpty()) outside.put(table.name(), others);
            var naming = rows.stream()
                    .filter(row -> row.startsWith("+")
                            && (!twinContent(row).isEmpty() || sent.stream().anyMatch(row::contains)))
                    .toList();
            if (!naming.isEmpty()) traces.put(table.name(), naming);
        }
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            for (Table table : changed) {
                jdbc.update("DELETE FROM public.\"%s\"".formatted(table.name()));
                jdbc.update("INSERT INTO public.\"%1$s\" (%2$s) OVERRIDING SYSTEM VALUE SELECT %2$s FROM %3$s.\"%1$s\""
                        .formatted(table.name(), columns(table), COPY));
            }
        });
        // The next request gets the same new ids, so two answers to the same request are equal.
        count(numbers);
        return new Changes(true, outside, traces);
    }

    private boolean ofFirstWorkspace(String row) {
        return WORKSPACE_ID.matcher(row).results().anyMatch(this::namesFirstWorkspace);
    }

    private boolean isOwn(String row, Set<String> written) {
        if (WORKSPACE_ID.matcher(row).find()) return ofFirstWorkspace(row);
        return twinContent(row).isEmpty()
                && (holdsOwnContent(row)
                        || caller.matcher(row).find()
                        || ids(row).stream().anyMatch(written::contains));
    }

    private boolean namesFirstWorkspace(MatchResult match) {
        return match.group(1).equals(Long.toString(workspaceId));
    }

    /** The same value in the twin workspace: its own id, name or address of the same kind. */
    static String twinOf(String text) {
        return translate(text, TWIN_MARKER, TWIN_SHIFT, Set.of());
    }

    /** A value of the same form that names nothing in either workspace. */
    static String unknownOf(String text) {
        String unknown = translate(text, UNKNOWN_MARKER, UNKNOWN_SHIFT, Set.of());
        if (unknown.equals(text))
            throw new IllegalArgumentException(
                    "No id and no marker in it, so it names nothing of a workspace: " + text);
        return unknown;
    }

    private static String translate(String text, String marker, long shift, Set<String> kept) {
        return TOKEN.matcher(text).replaceAll(match -> {
            String token = match.group();
            if (kept.contains(token.toLowerCase(Locale.ROOT))) return token;
            if (token.equalsIgnoreCase(MARKER)) return inCaseOf(token, marker);
            if (token.equals(HASH)) return "b".repeat(64);
            if (token.contains("-"))
                return UUID.nameUUIDFromBytes(
                                (marker + token.toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8))
                        .toString();
            return isId(token) ? Long.toString(Long.parseLong(token) + shift) : token;
        });
    }

    private static String inCaseOf(String token, String marker) {
        if (token.equals(token.toUpperCase(Locale.ROOT))) return marker.toUpperCase(Locale.ROOT);
        return Character.isUpperCase(token.charAt(0))
                ? Character.toUpperCase(marker.charAt(0)) + marker.substring(1)
                : marker;
    }

    /** What {@code text} holds of the twin workspace: its marker and its ids. */
    Set<String> twinContent(String text) {
        Set<String> found = new TreeSet<>(ids(text));
        found.retainAll(twinIds);
        if (text.toLowerCase(Locale.ROOT).contains(TWIN_MARKER)) found.add(TWIN_MARKER);
        return found;
    }

    /** Whether {@code text} holds the first workspace's marker or one of its ids. */
    boolean holdsOwnContent(String text) {
        return text.toLowerCase(Locale.ROOT).contains(MARKER)
                || ids(text).stream().anyMatch(ownIds::contains);
    }

    /** {@code text} with a stand-in for each random id that a request made, which no two answers share. */
    String withoutNewIds(String text) {
        return TOKEN.matcher(text).replaceAll(match -> {
            String token = match.group().toLowerCase(Locale.ROOT);
            boolean known = ownIds.contains(token) || twinIds.contains(token) || shared.contains(token);
            return known || !token.contains("-") ? match.group() : "<new>";
        });
    }

    private static Set<String> ids(String text) {
        return TOKEN.matcher(text)
                .results()
                .map(match -> match.group().toLowerCase(Locale.ROOT))
                .filter(token -> !token.equals(MARKER))
                .filter(token -> token.contains("-") || isId(token))
                .collect(Collectors.toSet());
    }

    private static boolean isId(String digits) {
        // Nineteen digits can be more than a long holds.
        return digits.length() < 19 ? Long.parseLong(digits) >= FIRST_ID : digits.compareTo(LARGEST_ID) <= 0;
    }

    /** A digest of the rows of each table. */
    private Map<String, String> digests() {
        String query = tables.stream()
                .map(table -> ("SELECT '%1$s' AS name, coalesce(md5(string_agg(d, '' ORDER BY d)), '') AS digest"
                                + " FROM (SELECT md5(r::text) AS d FROM public.\"%1$s\" r) rows")
                        .formatted(table.name()))
                .collect(Collectors.joining(" UNION ALL "));
        Map<String, String> digests = new TreeMap<>();
        jdbc.query(query, row -> {
            digests.put(row.getString(1), row.getString(2));
        });
        return digests;
    }

    /** The rows of the table that were added, with a plus sign, and that are gone, with a minus sign. */
    private List<String> difference(String table) {
        return jdbc.query(
                ("(SELECT '+ ' || to_jsonb(r)::text FROM public.\"%1$s\" r"
                                + " EXCEPT SELECT '+ ' || to_jsonb(r)::text FROM %2$s.\"%1$s\" r)"
                                + " UNION ALL (SELECT '- ' || to_jsonb(r)::text FROM %2$s.\"%1$s\" r"
                                + " EXCEPT SELECT '- ' || to_jsonb(r)::text FROM public.\"%1$s\" r)")
                        .formatted(table, COPY),
                (row, number) -> row.getString(1));
    }

    private void copyDatabase() {
        dropCopy();
        jdbc.execute("CREATE SCHEMA " + COPY);
        for (Table table : tables)
            jdbc.execute("CREATE TABLE %1$s.\"%2$s\" AS TABLE public.\"%2$s\"".formatted(COPY, table.name()));
    }

    private void dropCopy() {
        jdbc.execute("SET client_min_messages = warning");
        jdbc.execute("DROP SCHEMA IF EXISTS %s CASCADE".formatted(COPY));
    }

    private static String columns(Table table) {
        return table.columns().stream().map(column -> '"' + column + '"').collect(Collectors.joining(", "));
    }

    /** Ends the sweep: later tests of this JVM take ids where the earlier ones stopped. */
    @Override
    public void close() {
        dropCopy();
        count(sequences);
        connection.destroy();
    }
}
