package de.tum.cit.aet.hephaestus.platform.persistence;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

public final class PracticeDatabase {
    private PracticeDatabase() {}

    private static final Map<String, TestDatabase> NATIVE_TEMPLATES = new HashMap<>();

    public static synchronized TestDatabase withHistory(String context) throws Exception {
        var template = NATIVE_TEMPLATES.get(context);
        if (template == null) {
            String name = "history_" + context;
            template = PostgreSQLTestContainer.copyDatabase(name, NativePracticeFixture.schema(context));
            try (var input = Objects.requireNonNull(
                    PracticeDatabase.class.getResourceAsStream("/db/practice-native/history-rows.sql"))) {
                NativeOrganization.seed(template);
                execute(template, new String(input.readAllBytes(), StandardCharsets.UTF_8));
            } catch (Exception failure) {
                try {
                    PostgreSQLTestContainer.dropDatabase(name);
                } catch (SQLException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
            NATIVE_TEMPLATES.put(context, template);
        }
        return NativeOrganization.bind(TestDatabaseCleanup.copyDatabase(
                "practice_history_" + UUID.randomUUID().toString().replace("-", ""), template));
    }

    public static DriverManagerDataSource dataSource(TestDatabase database) {
        return new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
    }

    public static void execute(TestDatabase database, String sql) {
        new JdbcTemplate(dataSource(database)).execute(sql);
    }

    public static List<@Nullable String> column(TestDatabase database, String sql) {
        return JdbcClient.create(dataSource(database))
                .sql(sql)
                .query((RowMapper<@Nullable String>) (rows, index) -> rows.getString(1))
                .list();
    }
}
