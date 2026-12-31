package de.tum.cit.aet.hephaestus.platform.persistence;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import javax.xml.parsers.DocumentBuilderFactory;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.changelog.ChangeSet;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.w3c.dom.Element;

public final class PracticeMigrationFixture {
    private PracticeMigrationFixture() {}

    private static final Map<String, TestDatabase> NATIVE_TEMPLATES = new HashMap<>();
    private static final Pattern PULL_REQUEST_ITEM =
            Pattern.compile("INSERT INTO item\\s*\\(id,\\s*workspace_id,\\s*kind,\\s*source_id\\)\\s*"
                    + "VALUES\\s*\\((\\d+,\\s*\\d+,\\s*'scm\\.pull_request',\\s*\\d+)\\)");

    /**
     * A current schema that holds practice history: the rows are loaded on the 1.0 baseline, whose schema they were
     * dumped from, and every later change set then runs over them, as it does on a database with real history.
     */
    public static synchronized TestDatabase migratedDatabase(String context) throws Exception {
        var template = NATIVE_TEMPLATES.get(context);
        if (template == null) {
            template = PostgreSQLTestContainer.createDatabase("practice_history_" + context);
            try (var connection = dataSource(template).getConnection();
                    var liquibase = new Liquibase(
                            "db/master.xml",
                            new ClassLoaderResourceAccessor(),
                            DatabaseFactory.getInstance()
                                    .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
                var contexts = new Contexts(context);
                loadHistory(template, liquibase, contexts);
                liquibase.update(contexts);
            }
            NATIVE_TEMPLATES.put(context, template);
        }
        return TestDatabaseCleanup.copyDatabase(
                "native_model_" + UUID.randomUUID().toString().replace("-", ""), template);
    }

    /** The practice history of {@link #migratedDatabase}, on the schema just before {@code changelog}. */
    public static TestDatabase historyBefore(String context, String changelog) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "history_before_" + UUID.randomUUID().toString().replace("-", ""));
        try (var connection = dataSource(database).getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            loadHistory(database, liquibase, new Contexts(context));
        }
        upgradeBefore(database, context, changelog);
        return database;
    }

    private static void loadHistory(TestDatabase database, Liquibase liquibase, Contexts contexts) throws Exception {
        liquibase.update("1.0.0-baseline", contexts, new LabelExpression());
        try (var input = Objects.requireNonNull(
                PracticeMigrationFixture.class.getResourceAsStream("/db/practice-native/history-rows.sql"))) {
            execute(database, new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /** Loads the schema before {@code changelog}, then applies the chart roles as an upgrade does. */
    public static void upgradeBefore(TestDatabase database, String context, String changelog) throws Exception {
        upgradeBefore(
                database, context, changelog, change -> change.getFilePath().endsWith(changelog));
    }

    /** As {@link #upgradeBefore}, for an upgrade that stops inside a changelog. */
    static void upgradeBeforeChangeSet(TestDatabase database, String context, String id) throws Exception {
        upgradeBefore(database, context, id, change -> change.getId().equals(id));
    }

    private static void upgradeBefore(TestDatabase database, String context, String name, Predicate<ChangeSet> stop)
            throws Exception {
        String databaseName;
        try (var connection = dataSource(database).getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var contexts = new Contexts(context);
            var labels = new LabelExpression();
            var pending = liquibase.listUnrunChangeSets(contexts, labels);
            int before = IntStream.range(0, pending.size())
                    .filter(index -> stop.test(pending.get(index)))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException(name + " has no pending changeset"));
            liquibase.update(before, contexts, labels);
            databaseName = Objects.requireNonNull(connection.getCatalog());
        }
        PostgreSQLTestContainer.applyDatabaseRoles(databaseName);
    }

    /** Applies only the named changelog after {@link #upgradeBefore}, leaving every later migration pending. */
    public static void upgradeOnly(Liquibase liquibase, String context, String changelog) throws LiquibaseException {
        var contexts = new Contexts(context);
        var labels = new LabelExpression();
        var pending = liquibase.listUnrunChangeSets(contexts, labels);
        int count = (int) pending.stream()
                .takeWhile(change -> change.getFilePath().endsWith(changelog))
                .count();
        long own = pending.stream()
                .filter(change -> change.getFilePath().endsWith(changelog))
                .count();
        if (count == 0 || count != own) {
            throw new IllegalStateException("The next pending changesets must belong to " + changelog);
        }
        liquibase.update(count, contexts, labels);
    }

    /** Rolls back only this changelog; refuses before any rollback if a later migration has run. */
    static void rollbackOnly(Liquibase liquibase, String context, String changelog) throws LiquibaseException {
        var history = liquibase.getDatabase().getRanChangeSetList();
        int count = 0;
        for (int index = history.size() - 1;
                index >= 0 && history.get(index).getChangeLog().endsWith(changelog);
                index--) {
            count++;
        }
        long own = history.stream()
                .filter(change -> change.getChangeLog().endsWith(changelog))
                .count();
        if (count == 0 || count != own) {
            throw new IllegalStateException("Cannot roll back " + changelog + " while later changesets remain");
        }
        liquibase.rollback(count, new Contexts(context), new LabelExpression());
    }

    /** The statement of the change set at {@code position}, from 1, of the one changelog whose name ends so. */
    public static String statement(String changelog, int position) throws Exception {
        var files =
                new PathMatchingResourcePatternResolver().getResources("classpath*:db/changelog/next/*" + changelog);
        if (files.length != 1) throw new IllegalStateException(changelog + " names " + files.length + " changelogs");
        try (var input = files[0].getInputStream()) {
            var changeSet = (Element) DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .parse(input)
                    .getElementsByTagName("changeSet")
                    .item(position - 1);
            return changeSet.getElementsByTagName("sql").item(0).getTextContent();
        }
    }

    public static DriverManagerDataSource dataSource(TestDatabase database) {
        return new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
    }

    public static void execute(TestDatabase database, String sql) {
        new JdbcTemplate(dataSource(database)).execute(sql);
    }

    /**
     * A seed for schemas on both sides of the change that gives each piece of work one item. Before it an item could be
     * without its tool. After it, live work of a tool names the tool, so here the pull requests of the seed are of GitHub.
     */
    public static String withTheToolOfItems(TestDatabase database, String seed) {
        if (column(database, "SELECT to_regclass('public.item_connection') IS NULL")
                .contains("t")) return seed;
        var item = PULL_REQUEST_ITEM.matcher(seed);
        if (!item.find()) throw new IllegalStateException("The seed holds no pull request in the expected form");
        return item.replaceAll(
                "INSERT INTO item (id, workspace_id, kind, source_id, source_tool) VALUES ($1, 'GITHUB')");
    }

    public static List<@Nullable String> column(TestDatabase database, String sql) {
        return JdbcClient.create(dataSource(database))
                .sql(sql)
                .query((RowMapper<@Nullable String>) (rows, index) -> rows.getString(1))
                .list();
    }
}
