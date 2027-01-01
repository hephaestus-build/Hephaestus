package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationWork;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.SQLException;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class OrganizationBindingDatabaseTest {
    private static final OrganizationContext HOST = new OrganizationContext(1, "one.example.test", true);

    @Test
    void refusesEvenEmptyRelationsUntilTheTransactionBindsItsScope() {
        var database = TestDatabaseCleanup.createMigratedDatabase("binding");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute(
                "INSERT INTO organization(id,name,host,first_organization) VALUES (1,'One','one.example.test',true)");
        owner.execute("""
                INSERT INTO workspace(id, organization_id, display_name, slug, status, created_at)
                    VALUES (90, 1, 'Example', 'example', 'ACTIVE', now());
                INSERT INTO connection (id,workspace_id,kind,credentials_associated_data,state,origin,server_url,provider_team_id,config)
                    VALUES (93,90,'OUTLINE','fixture','ACTIVE','https://outline.test','https://outline.test','team','{"mode":"OUTLINE"}');
                INSERT INTO outline.collection(workspace_id, connection_id, collection_id, state, sync_status, updated_at)
                    VALUES (90, 93, 'visible', 'ENABLED', 'PENDING', now());
                """);
        var tables = owner.queryForList("""
                SELECT format('%I.%I', n.nspname, c.relname)
                FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE c.relrowsecurity AND c.relnamespace IN""" + OwnSchemas.OIDS, String.class);
        assertThat(tables).contains("public.account", "public.workspace", "slack.team_member");
        var app = PostgreSQLTestContainer.asApplication(database);
        var config = new HikariConfig();
        config.setJdbcUrl(app.jdbcUrl());
        config.setUsername(app.username());
        config.setPassword(app.password());
        config.setMaximumPoolSize(2);
        config.addDataSourceProperty("options", "-c row_security=off");
        config.addDataSourceProperty("prepareThreshold", "1");
        try (var pool = new HikariDataSource(config)) {
            var jdbc = new JdbcTemplate(pool);
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(pool);
            factory.setManagedTypes(PersistenceManagedTypes.of());
            factory.setMappingResources();
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.afterPropertiesSet();
            try {
                var manager = new EndedSessionTransactionManager();
                manager.setEntityManagerFactory(Objects.requireNonNull(factory.getObject()));
                manager.afterPropertiesSet();
                var transactions = new TransactionTemplate(manager);
                for (String table : tables) {
                    refused(jdbc, "SELECT 1 FROM " + table + " LIMIT 1");
                }
                HOST.bind()
                        .run(() -> transactions.executeWithoutResult(status -> {
                            var nested = new TransactionTemplate(manager);
                            nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                            var outer = backend(jdbc);
                            nested.executeWithoutResult(inner -> {
                                assertThat(backend(jdbc)).isNotEqualTo(outer);
                                assertBound(jdbc);
                                inner.setRollbackOnly();
                            });
                            assertThat(backend(jdbc)).isEqualTo(outer);
                            assertBound(jdbc);
                            jdbc.execute("SAVEPOINT before_read");
                            jdbc.execute("ROLLBACK TO SAVEPOINT before_read");
                            assertBound(jdbc);
                            jdbc.execute("PREPARE visible AS SELECT id FROM workspace");
                            jdbc.execute("EXECUTE visible");
                        }));
                HOST.bind().run(() -> {
                    OrganizationJobs.workspace(90)
                            .run(() -> transactions.executeWithoutResult(status -> {
                                assertThat(jdbc.queryForObject(
                                                "SELECT collection_id FROM outline.collection", String.class))
                                        .isEqualTo("visible");
                                for (String table : tables) {
                                    jdbc.execute("SELECT 1 FROM " + table + " LIMIT 1");
                                }
                                assertThat(jdbc.queryForObject("SELECT current_owner_workspace()", Long.class))
                                        .isEqualTo(90L);
                                var nested = new TransactionTemplate(manager);
                                nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                                nested.executeWithoutResult(inner -> {
                                    assertThat(jdbc.queryForObject("SELECT current_owner_workspace()", Long.class))
                                            .isEqualTo(90L);
                                    inner.setRollbackOnly();
                                });
                            }));
                    transactions.executeWithoutResult(status -> assertThat(jdbc.queryForObject(
                                    "SELECT nullif(current_setting('hephaestus.owner_workspace',true),'')",
                                    String.class))
                            .isNull());
                });
                // Evaluate each policy on a row of its own table type. PostgreSQL can skip it on an empty table.
                var reads = owner.queryForList("""
                        SELECT format('SELECT %s FROM jsonb_populate_record(NULL::%I.%I, ''{"workspace_id":90}'')',
                                      qual, schemaname, tablename)
                        FROM pg_policies WHERE cmd='ALL' AND qual LIKE '%required_workspace()%'
                        """, String.class).stream()
                        .map(Objects::requireNonNull)
                        .toList();
                assertThat(reads).anyMatch(read -> read.contains("outline.collection"));
                HOST.bind().run(() -> {
                    assertThatThrownBy(() -> transactions.executeWithoutResult(
                                    status -> jdbc.execute("SELECT collection_id FROM outline.collection")))
                            .rootCause()
                            .hasMessageContaining("no workspace is bound");
                    for (String read : reads) {
                        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> jdbc.execute(read)))
                                .as(read)
                                .rootCause()
                                .hasMessageContaining("no workspace is bound");
                    }
                });
                refused(jdbc, "EXECUTE visible");
                refused(jdbc, "PREPARE hidden AS SELECT id FROM workspace");
                HOST.bind()
                        .run(() -> transactions.executeWithoutResult(status -> {
                            jdbc.execute("PREPARE hidden AS SELECT id FROM workspace");
                            jdbc.execute("EXECUTE hidden");
                            status.setRollbackOnly();
                        }));
                refused(jdbc, "EXECUTE hidden");
                transactions.executeWithoutResult(status -> {
                    assertThat(jdbc.queryForObject("SELECT runtime_workspace_organization(1)", Long.class))
                            .isNull();
                    assertThat(jdbc.queryForObject("SHOW row_security", String.class))
                            .isEqualTo("off");
                });
                InstallationWork.bind()
                        .run(() -> transactions.executeWithoutResult(status -> {
                            assertThat(jdbc.queryForObject("SELECT current_organization()", Long.class))
                                    .isNull();
                            assertThat(jdbc.queryForObject("SHOW hephaestus.installation_worker", String.class))
                                    .isEqualTo("on");
                            jdbc.execute("SELECT 1 FROM provider_event");
                        }));
                refused(jdbc, "SELECT 1 FROM provider_event");
            } finally {
                factory.destroy();
            }
        }
    }

    private static Integer backend(JdbcTemplate jdbc) {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
    }

    private static void assertBound(JdbcTemplate jdbc) {
        assertThat(jdbc.queryForObject("SELECT current_organization()", Long.class))
                .isEqualTo(HOST.id());
        jdbc.execute("SELECT id FROM workspace");
    }

    private static void refused(JdbcTemplate jdbc, String query) {
        assertThatThrownBy(() -> jdbc.execute(query))
                .as(query)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("42501"));
    }
}
