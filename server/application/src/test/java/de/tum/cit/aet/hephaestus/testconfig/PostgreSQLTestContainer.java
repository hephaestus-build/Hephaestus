package de.tum.cit.aet.hephaestus.testconfig;

import com.github.dockerjava.api.exception.NotFoundException;
import de.tum.cit.aet.hephaestus.Application;
import de.tum.cit.aet.hephaestus.platform.persistence.DatabaseMigration;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.ExecConfig;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.ImageNameSubstitutor;
import org.testcontainers.utility.MountableFile;

public final class PostgreSQLTestContainer {

    private static final String DEFAULT_TEST_DB = "hephaestus_test";
    private static final String DEFAULT_TEST_USER = "test";
    private static final String DEFAULT_TEST_PASSWORD = "test";
    /** The schema owner, as the chart's migration Job logs in (docs/admin/kubernetes.mdx § Database roles). */
    public static final String OWNER_USER = "hephaestus_owner";

    // Distinct per run, so that a test can search the statement statistics and the log for them.
    private static final String OWNER_PASSWORD = "owner-" + UUID.randomUUID();

    /** The login of the server and the worker, as the chart's roles log in. */
    public static final String APP_USER = "hephaestus_app";

    private static final String APP_PASSWORD = "app-" + UUID.randomUUID();

    /**
     * The roles of the chart, as its migration Job sets them up (docs/admin/kubernetes.mdx § Database roles): the
     * default database is migrated by the owner and used by the application role.
     */
    private static final String CHART_FILES = "/tmp/chart-files/";

    /** The chart's SQL files, as the migration Job and the monitor Job run them. */
    private static final List<String> CHART_SQL =
            List.of("database-quiet.sql", "database-roles.sql", "database-monitor.sql", "database-reader.sql");

    private static final List<String> CHART_SCRIPTS = List.of("database-roles.sh", "database-monitor.sh");

    private static final List<String> CHART_FILE_NAMES = List.of(
            "database-quiet.sql",
            "database-roles.sql",
            "database-monitor.sql",
            "database-reader.sql",
            "database-roles.sh",
            "database-monitor.sh",
            "database-reader.sh",
            "scram-sha-256.pl");

    private static final String MIGRATED_TEMPLATE_DATABASE = "hephaestus_template_dev";
    private static final Pattern DATABASE_NAME = Pattern.compile("[a-z][a-z0-9_]*");
    private static final Pattern LAST_DAY = Pattern.compile("[0-9a-z-]+");

    private static final Logger LOGGER = LoggerFactory.getLogger(PostgreSQLTestContainer.class);
    private static final ScopedValue<TestDatabase> SELECTED = ScopedValue.newInstance();

    private static @Nullable PostgreSQLContainer container;
    private static boolean migratedTemplateReady;
    private static final Set<String> DEPLOYED_AGAIN = new HashSet<>();

    private PostgreSQLTestContainer() {}

    public static synchronized PostgreSQLContainer getInstance() {
        PostgreSQLContainer current = container;
        if (current == null) {
            current = createContainer();
            container = current;
        }
        return current;
    }

    /** Whether this test uses a database. A unit test does not. */
    static synchronized boolean started() {
        return container != null;
    }

    /** The default database as the application role: the login of every shared integration-test context. */
    public static TestDatabase application() {
        return asApplication(administrator());
    }

    /** The default database as the schema owner, which runs its migration. */
    public static TestDatabase owner() {
        return asOwner(administrator());
    }

    /**
     * The default database's schema owner, for a fixture that changes the schema: the application role that every
     * shared context uses cannot. Each call opens a connection per statement. Its DDL waits at most 30 seconds for a
     * lock: a test transaction that holds one would otherwise wait for this connection, unseen by PostgreSQL's
     * deadlock check, until the task's timeout.
     */
    public static JdbcTemplate ownerJdbc() {
        return ownerJdbc(SELECTED.isBound() ? SELECTED.get() : administrator());
    }

    /** A test whose context has its own database. Fixtures without a context then write where its application reads. */
    static ScopedValue.Carrier using(TestDatabase database) {
        return ScopedValue.where(SELECTED, database);
    }

    /** {@link #ownerJdbc()} of a context's own database. */
    public static JdbcTemplate ownerJdbc(TestDatabase database) {
        TestDatabase owner = asOwner(database);
        var dataSource = new OwnerDataSource(owner);
        var properties = new Properties();
        properties.setProperty("options", "-c lock_timeout=30s");
        dataSource.setConnectionProperties(properties);
        return new JdbcTemplate(dataSource);
    }

    /** Names the owner's own connection in a transaction, which is not the connection of the test's transaction. */
    static final class OwnerDataSource extends DriverManagerDataSource {
        private OwnerDataSource(TestDatabase owner) {
            super(owner.jdbcUrl(), owner.username(), owner.password());
        }
    }

    /** The default database as the container's superuser. */
    public static TestDatabase administrator() {
        PostgreSQLContainer postgres = getInstance();
        return new TestDatabase(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    public static TestDatabase asApplication(TestDatabase database) {
        return new TestDatabase(database.jdbcUrl(), APP_USER, APP_PASSWORD);
    }

    public static TestDatabase asOwner(TestDatabase database) {
        return new TestDatabase(database.jdbcUrl(), OWNER_USER, OWNER_PASSWORD);
    }

    /** Runs the chart's {@code files/database-roles.sql} in a database, as the chart's migration Job runs it. */
    public static synchronized void applyDatabaseRoles(String database) {
        validateDatabaseName(database);
        PostgreSQLContainer postgres = getInstance();
        ExecResult result = runDatabaseRoles(postgres, database, postgres.getUsername());
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("database-roles.sql failed: " + result.getStderr());
        }
    }

    /**
     * Runs the roles once more in the migrated database of a test context, as each later deployment does. Its grants
     * must not give back a right that a migration took.
     */
    static synchronized void deployRolesAgain(String jdbcUrl) {
        String path = jdbcUrl.split("\\?", 2)[0];
        String database = path.substring(path.lastIndexOf('/') + 1);
        if (DEPLOYED_AGAIN.contains(database)) return;
        applyDatabaseRoles(database);
        DEPLOYED_AGAIN.add(database);
    }

    /**
     * Runs the chart's {@code files/database-roles.sql} in a database as another administrator, such as a role with
     * CREATEROLE and CREATEDB that a managed PostgreSQL service gives, and returns how psql ended.
     */
    public static synchronized ExecResult runDatabaseRolesAs(String database, String administrator) {
        validateDatabaseName(database);
        validateDatabaseName(administrator);
        return runDatabaseRoles(getInstance(), database, administrator);
    }

    public static synchronized TestDatabase createDatabase(String name) {
        validateDatabaseName(name);
        PostgreSQLContainer postgres = getInstance();
        try (Connection connection = DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE \"" + name + "\"");
        } catch (SQLException exception) {
            throw new IllegalStateException("Failed to create test database " + name, exception);
        }
        return database(postgres, name);
    }

    public static synchronized TestDatabase createMigratedDatabase(String name) {
        validateDatabaseName(name);
        if (!migratedTemplateReady) {
            TestDatabase template = createDatabase(MIGRATED_TEMPLATE_DATABASE);
            applyDatabaseRoles(MIGRATED_TEMPLATE_DATABASE);
            // The context of a release: a trigger that only production has must refuse here too.
            runDatabaseMigration(asOwner(template), "prod");
            migratedTemplateReady = true;
        }
        return cloneDatabase(name, MIGRATED_TEMPLATE_DATABASE);
    }

    /** Runs the migration of the release, which also installs the sweep key that a server waits for. */
    public static void runDatabaseMigration(TestDatabase database, String contexts) {
        int status = Application.migrate(new String[] {
            "--spring.profiles.active=prod," + DatabaseMigration.PROFILE,
            "--spring.liquibase.contexts=" + contexts,
            "--spring.datasource.url=" + database.jdbcUrl(),
            "--spring.datasource.username=" + database.username(),
            "--spring.datasource.password=" + database.password(),
            "--spring.liquibase.user=" + database.username(),
            "--spring.liquibase.password=" + database.password(),
            "--hephaestus.security.encryption-key=" + TestSystemSecrets.DEFAULT_KEY,
            "--spring.main.banner-mode=off"
        });
        if (status != 0) throw new IllegalStateException("The database did not migrate");
    }

    public static synchronized TestDatabase createApplicationDatabase(String name) {
        var database = createMigratedDatabase(name);
        applyDatabaseRoles(name);
        return asApplication(database);
    }

    public static synchronized TestDatabase copyDatabase(String name, TestDatabase source) {
        validateDatabaseName(name);
        String templateName = source.jdbcUrl().substring(source.jdbcUrl().lastIndexOf('/') + 1);
        validateDatabaseName(templateName);
        return cloneDatabase(name, templateName);
    }

    public static void dropDatabase(String name) throws SQLException {
        validateDatabaseName(name);
        TestDatabase admin = administrator();
        try (Connection connection = DriverManager.getConnection(admin.jdbcUrl(), admin.username(), admin.password());
                Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE \"" + name + "\"");
        }
    }

    private static TestDatabase cloneDatabase(String name, String templateName) {
        PostgreSQLContainer postgres = getInstance();
        try (Connection connection = DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement statement = connection.createStatement()) {
            // PostgreSQL gives a copy to the role that makes it. A migration that creates a schema needs the owner.
            String owner;
            try (var found = statement.executeQuery(
                    "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = '" + templateName + "'")) {
                found.next();
                owner = found.getString(1);
            }
            statement.execute(
                    "CREATE DATABASE \"" + name + "\" TEMPLATE \"" + templateName + "\" OWNER \"" + owner + "\"");
        } catch (SQLException exception) {
            throw new IllegalStateException("Failed to clone test database " + name, exception);
        }
        return database(postgres, name);
    }

    public static void migrateDatabase(TestDatabase testDatabase, String contexts) {
        try (Connection connection =
                DriverManager.getConnection(testDatabase.jdbcUrl(), testDatabase.username(), testDatabase.password())) {
            Database database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (Liquibase liquibase = new Liquibase("db/master.xml", new ClassLoaderResourceAccessor(), database)) {
                liquibase.update(new Contexts(contexts));
            }
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to prepare migrated test database template", exception);
        }
    }

    public static String getLogs() {
        return getInstance().getLogs();
    }

    private static void validateDatabaseName(String name) {
        if (!DATABASE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid test database name: " + name);
        }
    }

    private static TestDatabase database(PostgreSQLContainer postgres, String name) {
        String jdbcUrl = "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + name;
        return new TestDatabase(jdbcUrl, postgres.getUsername(), postgres.getPassword());
    }

    public record TestDatabase(String jdbcUrl, String username, String password) {}

    // The local tag that CI prepares can disappear before this JVM starts.
    private static String image() {
        return image(
                System.getProperty("hephaestus.test.postgres-image", ""),
                ImageNameSubstitutor.instance(),
                PostgreSQLTestContainer::isLocalImage,
                () -> new ImageFromDockerfile()
                        .withDockerfile(Path.of(System.getProperty("basedir", "."), "../../docker/postgres/Dockerfile"))
                        .get());
    }

    /**
     * The named image when it is local, otherwise a build of the Dockerfile. The name is a local tag that no
     * registry has, so a lost image would otherwise become a pull refusal that reads as a failed test.
     */
    static String image(
            String resolved,
            Function<DockerImageName, DockerImageName> substitute,
            Predicate<String> isLocal,
            Supplier<String> build) {
        if (!resolved.isBlank()) {
            // Testcontainers applies the substitutor at startup. Inspect its result but pass the original tag.
            String started = substitute.apply(startedName(resolved)).asCanonicalNameString();
            if (isLocal.test(started)) {
                return resolved;
            }
            LOGGER.warn(
                    "postgres-test-image-fallback: {} is not a local image, so this JVM builds docker/postgres",
                    started);
        }
        return build.get();
    }

    private static DockerImageName startedName(String image) {
        return DockerImageName.parse(image).asCompatibleSubstituteFor("postgres");
    }

    private static boolean isLocalImage(String started) {
        try {
            DockerClientFactory.instance().client().inspectImageCmd(started).exec();
            return true;
        } catch (NotFoundException missing) {
            return false;
        }
    }

    /** The chart's {@code database-roles.sh}, the script that its migration Job runs from a ConfigMap. */
    private static ExecResult runDatabaseRoles(PostgreSQLContainer postgres, String database, String administrator) {
        return execShell(
                postgres,
                chartScriptCommand("database-roles.sh", database, administrator),
                Map.of("DATABASE_OWNER_PASSWORD", OWNER_PASSWORD, "DATABASE_APP_PASSWORD", APP_PASSWORD));
    }

    /**
     * Runs one of the chart's scripts, {@code database-roles.sh} or {@code database-monitor.sh}, as the chart's Jobs
     * run it, with the passwords in the environment, and returns how it ended.
     */
    public static synchronized ExecResult runChartScriptAs(
            String script, String database, String administrator, Map<String, String> environment) {
        return execShell(getInstance(), chartScriptCommand(script, database, administrator), environment);
    }

    /**
     * Runs the chart's {@code database-reader.sh} as an operator does, with the last day of access first and the
     * password in the environment, and returns how it ended.
     */
    public static synchronized ExecResult runDatabaseReaderAs(
            String database, String administrator, String lastDay, Map<String, String> environment) {
        validateDatabaseName(database);
        validateDatabaseName(administrator);
        if (!LAST_DAY.matcher(lastDay).matches()) {
            throw new IllegalArgumentException("Invalid last day: " + lastDay);
        }
        return execShell(
                getInstance(),
                "sh " + CHART_FILES + "database-reader.sh " + lastDay + " --username=" + administrator + " --dbname="
                        + database,
                environment);
    }

    private static String chartScriptCommand(String script, String database, String administrator) {
        if (!CHART_SCRIPTS.contains(script)) {
            throw new IllegalArgumentException("Not a chart script: " + script);
        }
        validateDatabaseName(database);
        validateDatabaseName(administrator);
        return "sh " + CHART_FILES + script + " --username=" + administrator + " --dbname=" + database;
    }

    /**
     * Runs files of the chart's {@code files/} in one psql session, with the given environment, and returns how psql
     * ended. psql reads each password from its environment, as the chart's Jobs give them.
     */
    public static synchronized ExecResult runChartSqlAs(
            String database, String administrator, Map<String, String> environment, List<String> files) {
        validateDatabaseName(database);
        validateDatabaseName(administrator);
        return runChartSql(getInstance(), database, administrator, environment, files);
    }

    private static ExecResult runChartSql(
            PostgreSQLContainer postgres,
            String database,
            String administrator,
            Map<String, String> environment,
            List<String> files) {
        return execShell(
                postgres, chartSqlScript(database, administrator, environment.keySet(), files, List.of()), environment);
    }

    /**
     * The shell script that runs files of the chart's {@code files/} in one psql session, as the chart's Jobs do. It
     * turns each {@code *_PASSWORD} variable of the environment into its {@code *_VERIFIER} with the chart's
     * {@code scram-sha-256.pl}: psql sends only verifiers, and no command line holds a password.
     */
    public static String chartSqlScript(
            String database,
            String administrator,
            Collection<String> environment,
            List<String> files,
            List<String> psqlOptions) {
        validateDatabaseName(database);
        validateDatabaseName(administrator);
        var script = new StringBuilder("set -e\n");
        for (String variable : environment.stream().sorted().toList()) {
            if (variable.matches("DATABASE_[A-Z]+_PASSWORD")) {
                script.append("export ")
                        .append(variable.replace("_PASSWORD", "_VERIFIER"))
                        .append("=\"$(perl " + CHART_FILES + "scram-sha-256.pl ")
                        .append(variable)
                        .append(")\"\n");
            }
        }
        script.append("psql --no-psqlrc --quiet --username=")
                .append(administrator)
                .append(" --dbname=")
                .append(database);
        for (String option : psqlOptions) {
            script.append(' ').append(option);
        }
        for (String file : files) {
            if (!CHART_SQL.contains(file)) {
                throw new IllegalArgumentException("Not a chart SQL file: " + file);
            }
            script.append(" --file=").append(CHART_FILES).append(file);
        }
        return script.append('\n').toString();
    }

    /** Runs a shell script in the container, with the given environment, and returns how it ended. */
    public static synchronized ExecResult execShell(String script, Map<String, String> environment) {
        return execShell(getInstance(), script, environment);
    }

    private static ExecResult execShell(PostgreSQLContainer postgres, String script, Map<String, String> environment) {
        try {
            return postgres.execInContainer(ExecConfig.builder()
                    .command(new String[] {"sh", "-c", script})
                    .envVars(environment)
                    .build());
        } catch (IOException exception) {
            throw new IllegalStateException("The shell could not run", exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The shell was interrupted", exception);
        }
    }

    /**
     * Privileges that only tests give the roles of the application and the schema. A fixture writes rows that the
     * triggers and foreign keys would refuse, in the test's own transaction, with {@code SET LOCAL
     * session_replication_role = replica}. A fixture of the owner also sees that a statement of the application waits.
     */
    private static void grantTestFixtures(PostgreSQLContainer postgres) {
        try (Connection connection = DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement statement = connection.createStatement()) {
            statement.execute("GRANT SET ON PARAMETER session_replication_role TO " + APP_USER + ", " + OWNER_USER);
            statement.execute("GRANT pg_read_all_stats TO " + OWNER_USER);
        } catch (SQLException exception) {
            throw new IllegalStateException("Failed to grant the test fixtures", exception);
        }
    }

    // Ryuk stops this singleton after JVM exit, keeping it available while Spring closes cached contexts.
    @SuppressWarnings("resource")
    private static PostgreSQLContainer createContainer() {
        PostgreSQLContainer newContainer = new PostgreSQLContainer(startedName(image()))
                // The image is local in every case: a resolved tag or this JVM's own build. No registry has it.
                .withImagePullPolicy(ignored -> false)
                .withDatabaseName(DEFAULT_TEST_DB)
                .withUsername(DEFAULT_TEST_USER)
                .withPassword(DEFAULT_TEST_PASSWORD)
                // Up to 32 cached test contexts each hold a pool of up to 10 connections, and one running test
                // can add pools of its own (role contexts up to the worker's 32, two replicas of 4). PostgreSQL's
                // default of 100 is below that bound.
                .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=400")
                // The statistics of every database that a test keeps grow in /dev/shm, and the database tests keep one
                // migrated database for most classes. Docker's default of 64 MB is below that.
                .withSharedMemorySize(256L * 1024 * 1024)
                .withTmpFs(Map.of("/var/lib/postgresql", "rw"));

        newContainer.start();
        for (String file : CHART_FILE_NAMES) {
            newContainer.copyFileToContainer(
                    MountableFile.forHostPath(
                            Path.of(System.getProperty("basedir", "."), "../../deploy/chart/hephaestus/files", file)),
                    CHART_FILES + file);
        }
        ExecResult roles = runDatabaseRoles(newContainer, DEFAULT_TEST_DB, newContainer.getUsername());
        if (roles.getExitCode() != 0) {
            throw new IllegalStateException("database-roles.sql failed: " + roles.getStderr());
        }
        grantTestFixtures(newContainer);
        LOGGER.info(
                "Started PostgreSQL Testcontainer: jdbcUrl={}, username={}, database={}",
                newContainer.getJdbcUrl(),
                newContainer.getUsername(),
                newContainer.getDatabaseName());

        return newContainer;
    }
}
