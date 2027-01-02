package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class SlackWebhookRegistrationDatabaseTest {
    @Test
    void checksTheHostBeforeVerifyingASlackSignature() {
        var database = TestDatabaseCleanup.createMigratedDatabase("slack_webhook");
        NativeOrganization.seed(database);
        var first = PostgreSQLTestContainer.asApplication(NativeOrganization.bind(database));
        var other = NativeOrganization.otherApplication(database);
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        var local = UUID.randomUUID();
        var shared = UUID.randomUUID();
        owner.update("""
                INSERT INTO integration_server(organization_id,type,server_url)
                VALUES (978000,'SLACK','https://slack.com')
                """);
        owner.update("""
                INSERT INTO integration_app(id,organization_id,server_id,client_id,client_secret,scopes,version,native_app_id,signing_secret)
                SELECT ?,organization_id,id,'local','fixture','',0,'ALOCAL','fixture'
                FROM integration_server WHERE organization_id=978000 AND type='SLACK'
                """, local);
        owner.update("""
                INSERT INTO integration_app(id,type,server_url,client_id,client_secret,scopes,version,native_app_id,signing_secret)
                VALUES (?,'SLACK','https://slack.com','shared','fixture','',0,'ASHARED','fixture')
                """, shared);

        assertThat(visible(first, local)).isTrue();
        assertThat(visible(other, local)).isFalse();
        assertThat(visible(first, shared)).isTrue();
        assertThat(visible(other, shared)).isTrue();
        assertThat(visible(PostgreSQLTestContainer.asApplication(database), shared))
                .isFalse();
        owner.update("UPDATE integration_app SET disabled_at=now() WHERE id=?", local);
        assertThat(visible(first, local)).isFalse();
    }

    private static boolean visible(TestDatabase database, UUID id) {
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        var jdbc = JdbcClient.create(source);
        var transaction = new TransactionTemplate(new JdbcTransactionManager(source));
        return Boolean.TRUE.equals(transaction.execute(status -> {
            String check = "SELECT EXISTS(SELECT FROM public.webhook_registration(?))";
            assertThat(jdbc.sql(check).param(id).query(Boolean.class).single()).isFalse();
            jdbc.sql("SELECT set_config('hephaestus.webhook_registration', 'on', true)")
                    .query(String.class)
                    .single();
            return jdbc.sql(check).param(id).query(Boolean.class).single();
        }));
    }
}
