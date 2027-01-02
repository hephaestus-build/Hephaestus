package de.tum.cit.aet.hephaestus.accounts.identities.provider;

import static de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind.FIGMA;
import static de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.WorkspaceApps.Registration;
import de.tum.cit.aet.hephaestus.organizations.workspaces.adapter.WorkspaceAppLookup;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
            var apps = new WorkspaceAppLookup(jdbc, new AppCredentials(jdbc, secrets));
            assertThat(apps.select(first, FIGMA)).isEmpty();
            new TransactionTemplate(new JdbcTransactionManager(source)).executeWithoutResult(tx -> {
                jdbc.sql("SELECT set_config('hephaestus.organization_id', ?, true)")
                        .param(organization.toString())
                        .query(String.class)
                        .single();
                assertThat(apps.select(first, FIGMA)).isEmpty();
                choose(owner, server, offered.appId());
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
        String counts = "SELECT linked_accounts FROM public.app_dependents(?)";
        assertThat(first.sql(counts).param(id).query(Long.class).single()).isZero();
        assertThat(other.sql(counts).param(id).query(Long.class).optional()).isEmpty();
        assertThat(first.sql(counts).param(UUID.randomUUID()).query(Long.class).optional())
                .isEmpty();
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

    @Test
    void shouldWithdrawOnlyTheChosenAppAndNeverInheritPermissionByAddress() {
        var database = TestDatabaseCleanup.createMigratedDatabase("app_choices");
        NativeOrganization.seed(database);
        var owner = JdbcClient.create(PostgreSQLTestContainer.ownerJdbc(database));
        var first = client(PostgreSQLTestContainer.asApplication(NativeOrganization.bind(database)));
        var second = client(NativeOrganization.otherApplication(database));
        var one = new WorkspaceAppLookup(first, new AppCredentials(first, secrets));
        var two = new WorkspaceAppLookup(second, new AppCredentials(second, secrets));
        long alpha = workspace(owner, 978000, "alpha");
        long beta = workspace(owner, 978100, "beta");
        long a = server(owner, 978000);
        long b = server(owner, 978100);
        var offered = app(owner, null, null, null);
        var id = offered.appId();
        var firstOffers = new InstallationApps(first);
        var secondOffers = new InstallationApps(second);
        assertThat(firstOffers.list().getFirst().allowed()).isFalse();
        assertThat(firstOffers.allow(a, id)).isTrue();
        assertThat(secondOffers.list().getFirst().allowed()).isFalse();
        assertThat(secondOffers.allow(b, id)).isTrue();
        assertThat(firstOffers.list().getFirst().allowed()).isTrue();
        assertThat(one.available(alpha, id)).isTrue();
        assertThat(two.available(beta, id)).isTrue();
        assertThat(one.available(beta, id)).isFalse();
        assertThat(firstOffers.withdraw(id)).isTrue();
        assertThat(one.available(alpha, id)).isFalse();
        assertThat(one.find(alpha, FIGMA, id)).isEmpty();
        assertThat(two.find(beta, FIGMA, id)).contains(offered);
        assertThat(firstOffers.allow(a, id)).isTrue();
        assertThat(one.find(alpha, FIGMA, id)).contains(offered);
        owner.sql("UPDATE integration_app SET disabled_at=now() WHERE id=?")
                .param(id)
                .update();
        assertThat(one.available(alpha, id)).isFalse();
        assertThat(two.available(beta, id)).isFalse();
        assertThat(firstOffers.list().getFirst().enabled()).isFalse();
        assertThat(firstOffers.list().getFirst().allowed()).isTrue();
        var replacement = app(owner, null, null, null);
        assertThat(firstOffers.allow(a, replacement.appId())).isFalse();
        assertThat(firstOffers.withdraw(replacement.appId())).isFalse();
        assertThat(one.select(alpha, FIGMA)).isEmpty();
        assertThat(two.available(beta, replacement.appId())).isFalse();
        owner.sql("UPDATE integration_app SET disabled_at=NULL WHERE id=?")
                .param(id)
                .update();
        assertThat(one.select(alpha, FIGMA)).contains(offered);
        assertThat(two.select(beta, FIGMA)).contains(offered);
        var local = app(owner, 978000L, null, a);
        assertThat(two.find(beta, FIGMA, local.appId())).isEmpty();
        assertThat(two.find(alpha, FIGMA, local.appId())).isEmpty();
        assertThatThrownBy(() -> choose(first, a, local.appId())).isInstanceOf(DataAccessException.class);
        long wrong = owner.sql(
                        "INSERT INTO integration_server(organization_id,type,server_url) VALUES(978100,'SLACK','https://slack.com') RETURNING id")
                .query(Long.class)
                .single();
        assertThatThrownBy(() -> choose(second, wrong, id)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(
                        () -> owner.sql("UPDATE integration_app SET server_url='https://other.example.test' WHERE id=?")
                                .param(id)
                                .update())
                .isInstanceOf(DataAccessException.class);
        owner.sql("INSERT INTO organization(id,name,host) VALUES (978200,'Third','third.example.test')")
                .update();
        var gamma = workspace(owner, 978200, "gamma");
        long privateServer = owner.sql("""
                INSERT INTO integration_server(organization_id,workspace_id,type,server_url)
                VALUES (978200,?,'FIGMA','https://www.figma.com') RETURNING id
                """).param(gamma).query(Long.class).single();
        assertThatThrownBy(() -> choose(owner, privateServer, id)).isInstanceOf(DataAccessException.class);
        owner.sql("DELETE FROM integration_app WHERE id=?").param(id).update();
        assertThat(two.select(beta, FIGMA)).isEmpty();
        assertThat(owner.sql(
                                "SELECT count(*) FROM integration_server WHERE id IN (?,?) AND installation_app_id IS NULL")
                        .params(a, b)
                        .query(Long.class)
                        .single())
                .isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UPDATE workspace SET status='SUSPENDED' WHERE id=?", "DELETE FROM workspace WHERE id=?"})
    void shouldSerializeAppSelectionWithSuspensionAndDeletion(String change) throws Exception {
        var database = TestDatabaseCleanup.createMigratedDatabase("app_lock");
        NativeOrganization.seed(database);
        var owner = JdbcClient.create(PostgreSQLTestContainer.ownerJdbc(database));
        var selectedFirst = workspace(owner, 978000, "selected-first");
        var changedFirst = workspace(owner, 978000, "changed-first");
        var registered = app(owner, 978000L, null, server(owner, 978000));
        var role = PostgreSQLTestContainer.asApplication(NativeOrganization.bind(database));
        try (var reader = new SingleConnectionDataSource(role.jdbcUrl(), role.username(), role.password(), true);
                var writer = new SingleConnectionDataSource(role.jdbcUrl(), role.username(), role.password(), true)) {
            var read = JdbcClient.create(reader);
            var write = JdbcClient.create(writer);
            var lookup = new WorkspaceAppLookup(read, new AppCredentials(read, secrets));
            var selection = new TransactionTemplate(new JdbcTransactionManager(reader));
            var update = new TransactionTemplate(new JdbcTransactionManager(writer));
            int readerId =
                    read.sql("SELECT pg_backend_pid()").query(Integer.class).single();
            int writerId =
                    write.sql("SELECT pg_backend_pid()").query(Integer.class).single();
            var changed = selection.execute(tx -> {
                assertThat(lookup.select(selectedFirst, FIGMA)).contains(registered);
                var pending = CompletableFuture.supplyAsync(
                        () -> write.sql(change).param(selectedFirst).update());
                waitForLock(read, writerId);
                return pending;
            });
            assertThat(Objects.requireNonNull(changed).get(10, TimeUnit.SECONDS))
                    .isOne();
            assertThat(lookup.select(selectedFirst, FIGMA)).isEmpty();
            var selected = update.execute(tx -> {
                assertThat(write.sql(change).param(changedFirst).update()).isOne();
                var pending = CompletableFuture.supplyAsync(
                        () -> selection.execute(ignored -> lookup.find(changedFirst, FIGMA, registered.appId())));
                waitForLock(write, readerId);
                return pending;
            });
            assertThat(Objects.requireNonNull(selected).get(10, TimeUnit.SECONDS))
                    .isEmpty();
        }
    }

    private static void waitForLock(JdbcClient holder, int waiter) {
        await().until(() -> holder.sql("SELECT pg_backend_pid() = ANY(pg_blocking_pids(?))")
                .param(waiter)
                .query(Boolean.class)
                .single());
    }

    private static long server(JdbcClient jdbc, long organization) {
        return jdbc.sql(
                        "INSERT INTO integration_server(organization_id,type,server_url) VALUES (?,'FIGMA','https://www.figma.com') RETURNING id")
                .param(organization)
                .query(Long.class)
                .single();
    }

    private static void choose(JdbcClient jdbc, long server, @Nullable UUID id) {
        assertThat(jdbc.sql("UPDATE integration_server SET installation_app_id=? WHERE id=?")
                        .param(id)
                        .param(server)
                        .update())
                .isOne();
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
