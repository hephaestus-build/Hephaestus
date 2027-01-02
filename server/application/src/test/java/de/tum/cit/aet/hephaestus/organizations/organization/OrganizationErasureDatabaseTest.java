package de.tum.cit.aet.hephaestus.organizations.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class OrganizationErasureDatabaseTest {
    @Test
    void onlyTheDueOrganizationCanFinishAfterEveryPurgeAndShipment() {
        var database = TestDatabaseCleanup.createMigratedDatabase("organization_erasure");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
            INSERT INTO organization (id, name, host, first_organization) VALUES
                (1, 'Same', 'a.example.test', true), (2, 'Same', 'b.example.test', false);
            INSERT INTO account (organization_id,id,display_name) VALUES (1,11,'Sam'),(2,12,'Sam');
            INSERT INTO workspace (organization_id,id,slug,display_name,status,created_at)
                VALUES (1,21,'same','Same','ACTIVE',now()),(2,22,'same','Same','ACTIVE',now());
            INSERT INTO integration_server (organization_id,id,type,server_url)
                VALUES (1,31,'GITHUB','https://github.com'),(2,32,'GITHUB','https://github.com');
            INSERT INTO mentoring_organization (organization_id) VALUES (1),(2);
            INSERT INTO review_organization (organization_id) VALUES (1),(2);
            INSERT INTO public_usage_policy (organization_id) VALUES (1),(2);
            INSERT INTO config_audit_event(organization_id,workspace_id,actor_kind,entity_type,entity_id,action,changed_keys)
                VALUES (2,22,'SYSTEM','WORKSPACE_ROLE','member','CREATED','{role}');
            INSERT INTO auth_event(organization_id,server_id,event_type,result)
                VALUES (1,31,'ORGANIZATION_CHANGED','SUCCESS'),(2,32,'ORGANIZATION_CHANGED','SUCCESS');
            INSERT INTO passkey_challenge(organization_id,id,expires_at,options_json,purpose,token_id,account_id)
                VALUES (2,gen_random_uuid(),now(),'{}','REGISTER',gen_random_uuid(),12);
            INSERT INTO consent_decision(organization_id,purpose,granted,mechanism,notice_version,occurred_at)
                VALUES (2,'TERMS_ACCEPTANCE',true,'FIRST_LOGIN_INTERSTITIAL','v1',now());
            INSERT INTO event_publication(organization_id,id,listener_id,event_type,serialized_event,publication_date)
                VALUES (1,gen_random_uuid(),'listener','event','{}',now()),(2,gen_random_uuid(),'listener','event','{}',now());
            """);
        var other = snapshot(owner);
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            String finish = "SELECT finish_organization_erasure()";
            assertThatThrownBy(() -> jdbc.update("DELETE FROM organization WHERE id=2"))
                    .hasStackTraceContaining("permission denied");
            assertThatThrownBy(() -> jdbc.queryForList("SELECT * FROM organization_erasure"))
                    .hasStackTraceContaining("permission denied");
            assertThat(jdbc.queryForObject(finish, Boolean.class)).isFalse();
            jdbc.execute("SET hephaestus.organization_id='1'");
            assertThat(jdbc.queryForObject(finish, Boolean.class)).isFalse();
            jdbc.execute("SET hephaestus.organization_id='2'");
            owner.execute("UPDATE organization SET state='ERASING',erase_after=now()+interval '30 days' WHERE id=2");
            assertThat(jdbc.queryForObject(finish, Boolean.class)).isFalse();
            owner.execute("UPDATE organization SET erase_after=now() WHERE id=2");
            assertThat(jdbc.queryForObject(finish, Boolean.class)).isFalse();
            owner.execute("UPDATE workspace SET status='PURGED' WHERE id=22");
            assertThat(jdbc.queryForObject(finish, Boolean.class)).isFalse();
            owner.execute("UPDATE account SET status='DELETED',deleted_at=now() WHERE id=12");
            assertThat(jdbc.queryForObject(finish, Boolean.class)).isFalse();
            owner.execute("""
                INSERT INTO privacy_journal(organization_id,entry_id,kind,refs,requires_shipping)
                  VALUES (2,gen_random_uuid(),'ORGANIZATION_ERASED','{"organizationId":2}',true)
                """);
            assertThat(jdbc.queryForObject(finish, Boolean.class)).isFalse();
            owner.execute("UPDATE privacy_journal SET shipped_at=now() WHERE organization_id=2");
            owner.execute("""
                    INSERT INTO artifact(organization_id,workspace_id,id,request_key,state,created_at)
                    VALUES (2,22,gen_random_uuid(),'forgotten','deleted',now())
                    """);
            assertThatThrownBy(() -> jdbc.queryForObject(finish, Boolean.class))
                    .hasStackTraceContaining("Organization purge is incomplete in artifact");
            owner.execute("UPDATE artifact SET erased_at=now() WHERE organization_id=2");
            assertThat(jdbc.queryForObject(finish, Boolean.class)).isTrue();
            assertThat(jdbc.queryForObject(finish, Boolean.class)).isFalse();
            jdbc.execute("SET hephaestus.organization_id='1'");
            String forget = "DELETE FROM auth_event WHERE organization_id=1";
            assertThatThrownBy(() -> owner.execute(forget))
                    .as("the owner of the table, without a finished erasure")
                    .hasStackTraceContaining("auth_event is append-only");
            jdbc.execute("SET hephaestus.erased_audit='organization:1'");
            assertThatThrownBy(() -> jdbc.execute(forget))
                    .as("the application, which names an organization itself")
                    .hasStackTraceContaining("auth_event is append-only");
            for (String statement : new String[] {
                "SELECT organization_id FROM organization_erasure",
                "INSERT INTO organization_erasure(organization_id) VALUES (1)",
                "UPDATE organization_erasure SET erased_at=now()",
                "DELETE FROM organization_erasure"
            }) {
                assertThatThrownBy(() -> jdbc.execute(statement))
                        .as(statement)
                        .hasStackTraceContaining("permission denied");
            }
        }
        assertThat(owner.queryForList(
                        "SELECT organization_id FROM organization_erasure WHERE erased_at IS NOT NULL", Long.class))
                .containsExactly(2L);
        assertThat(snapshot(owner)).isEqualTo(other);
        assertThat(owner.queryForList("SELECT id FROM organization", Long.class))
                .containsExactly(1L);
        // No foreign key leads from this table to the organization, so the catalog test does not see it.
        assertThat(owner.queryForList("SELECT organization_id FROM event_publication", Long.class))
                .containsExactly(1L);
        for (String table : new String[] {
            "workspace",
            "account",
            "integration_server",
            "mentoring_organization",
            "review_organization",
            "public_usage_policy",
            "privacy_journal",
            "config_audit_event",
            "auth_event",
            "passkey_challenge",
            "consent_decision"
        }) {
            assertThat(owner.queryForList(
                            "SELECT organization_id FROM " + table + " WHERE organization_id=2", Long.class))
                    .as(table)
                    .isEmpty();
        }
    }

    private static String snapshot(JdbcTemplate owner) {
        return Objects.requireNonNull(owner.queryForObject("""
            SELECT jsonb_build_array(o,a,w,s,p)::text FROM organization o
            JOIN account a ON a.organization_id=o.id
            JOIN workspace w ON w.organization_id=o.id
            JOIN integration_server s ON s.organization_id=o.id
            JOIN public_usage_policy p ON p.organization_id=o.id WHERE o.id=1
            """, String.class));
    }
}
