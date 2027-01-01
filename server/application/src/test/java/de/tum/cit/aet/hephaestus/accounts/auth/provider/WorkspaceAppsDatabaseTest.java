package de.tum.cit.aet.hephaestus.accounts.auth.provider;

import static de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind.FIGMA;
import static de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceApps.Registration;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class WorkspaceAppsDatabaseTest {
    private final SystemSecrets secrets = TestSystemSecrets.systemSecrets(TestSystemSecrets.DEFAULT_KEY);

    @Test
    void shouldBindAnExchangeToTheChosenAppAndRefuseForeignOrAmbiguousRegistrations() {
        var database = TestDatabaseCleanup.createMigratedDatabase("workspace_apps");
        var owner = JdbcClient.create(PostgreSQLTestContainer.ownerJdbc(database));
        var organization = owner.sql(
                        "INSERT INTO organization(name, host) VALUES ('Course','course.example.test') RETURNING id")
                .query(Long.class)
                .single();
        var first = workspace(owner, organization, "first");
        var second = workspace(owner, organization, "second");
        var server = owner.sql("""
                INSERT INTO integration_server(organization_id, type, server_url, created_at)
                VALUES (?, 'FIGMA', 'https://www.figma.com', now()) RETURNING id
                """).param(organization).query(Long.class).single();
        var offered = app(owner, null, null, null);
        var databaseRole = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(
                databaseRole.jdbcUrl(), databaseRole.username(), databaseRole.password(), true)) {
            var jdbc = JdbcClient.create(source);
            var apps = new WorkspaceAppLookup(jdbc, secrets);
            assertThat(apps.select(first, FIGMA)).isEmpty();
            new TransactionTemplate(new JdbcTransactionManager(source)).executeWithoutResult(tx -> {
                jdbc.sql("SELECT set_config('hephaestus.organization_id', ?, true)")
                        .param(organization.toString())
                        .query(String.class)
                        .single();
                assertThat(apps.select(first, FIGMA)).contains(offered);
                var shared = app(owner, organization, null, server);
                assertThat(apps.select(first, FIGMA)).contains(shared);
                var local = app(owner, organization, first, server);
                assertThat(apps.select(first, FIGMA)).contains(local);
                assertThat(apps.select(second, FIGMA)).contains(shared);
                assertThat(apps.find(first, FIGMA, offered.appId())).contains(offered);
                assertThat(apps.find(first, FIGMA, shared.appId())).contains(shared);
                assertThat(apps.find(first, GITHUB, local.appId())).isEmpty();
                assertThat(apps.find(second, FIGMA, local.appId())).isEmpty();
                assertThat(apps.find(first, FIGMA, UUID.randomUUID())).isEmpty();
                assertThat(local.toString()).doesNotContain(local.clientSecret(), local.clientId());
                owner.sql("UPDATE integration_app SET disabled_at=now() WHERE id=?")
                        .param(local.appId())
                        .update();
                assertThat(apps.select(first, FIGMA)).contains(shared);
                assertThat(apps.find(first, FIGMA, local.appId())).isEmpty();
                owner.sql("UPDATE integration_app SET disabled_at=NULL WHERE id=?")
                        .param(local.appId())
                        .update();
                app(owner, organization, first, server);
                assertThat(apps.select(first, FIGMA)).isEmpty();
                assertThat(apps.find(first, FIGMA, local.appId())).contains(local);
                owner.sql("DELETE FROM integration_app WHERE id=?")
                        .param(local.appId())
                        .update();
                assertThat(apps.find(first, FIGMA, local.appId())).isEmpty();
            });
        }
    }

    @Test
    void shouldOnlyChangeAnInstallationOfferFromTheFirstHost() {
        var database = TestDatabaseCleanup.createMigratedDatabase("instance_offers");
        var owner = PostgreSQLTestContainer.asOwner(database);
        PostgreSQLTestContainer.ownerJdbc(database).update("""
                INSERT INTO organization(id,name,host,first_organization)
                VALUES (978000,'Setup','setup.example.test',true)
                """);
        var first = client(PostgreSQLTestContainer.asApplication(NativeOrganization.bind(database)));
        var other = client(NativeOrganization.otherApplication(owner));
        var offer = app(first, null, null, null);
        var id = offer.appId();
        assertThat(other.sql("SELECT type FROM integration_app WHERE id=?")
                        .param(id)
                        .query(String.class)
                        .single())
                .isEqualTo("FIGMA");
        assertThatThrownBy(() -> app(other, null, null, null))
                .isInstanceOf(DataAccessException.class)
                .hasStackTraceContaining("row-level security");
        String rotate = "UPDATE integration_app SET version=version+1 WHERE id=?";
        assertThat(other.sql(rotate).param(id).update()).isZero();
        assertThat(other.sql("DELETE FROM integration_app WHERE id=?").param(id).update())
                .isZero();
        assertThat(first.sql(rotate).param(id).update()).isOne();
    }

    private static JdbcClient client(PostgreSQLTestContainer.TestDatabase database) {
        return JdbcClient.create(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    private long workspace(JdbcClient jdbc, long organization, String slug) {
        return jdbc.sql("""
                INSERT INTO workspace(organization_id, display_name, slug, status, created_at)
                VALUES (?, 'Project', ?, 'ACTIVE', now()) RETURNING id
                """).params(organization, slug).query(Long.class).single();
    }

    private Registration app(
            JdbcClient jdbc, @Nullable Long organization, @Nullable Long workspace, @Nullable Long server) {
        var id = UUID.randomUUID();
        var registration = new Registration(id, "client-" + id, "secret-" + id, "file_metadata:read", null);
        jdbc.sql("""
                INSERT INTO integration_app(id,organization_id,workspace_id,server_id,type,server_url,client_id,client_secret,scopes,version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                """)
                .param(id)
                .param(organization)
                .param(workspace)
                .param(server)
                .param(organization == null ? "FIGMA" : null)
                .param(organization == null ? "https://www.figma.com" : null)
                .param(registration.clientId())
                .param(secrets.sealText(registration.clientSecret(), IntegrationApp.secretBinding(id)))
                .param(registration.scopes())
                .update();
        return registration;
    }
}
