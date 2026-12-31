package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

@Tag("database")
class MonthlyBudgetMigrationTest {
    static final String CHANGELOG = "-feat-monthly-model-budgets.xml";

    @Test
    void shouldCarryEachChoiceAndCountOnlyRetainedCallsOfThisMonthOnce() throws Exception {
        var db = TestDatabaseCleanup.createDatabase("monthly_budget_upgrade");
        PracticeMigrationFixture.upgradeBefore(db, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(db, """
                INSERT INTO workspace(id, account_login, account_type, display_name, slug, status,
                    monthly_llm_budget_usd, monthly_llm_budget_unlimited_origin, monthly_byo_llm_budget_unlimited_origin)
                VALUES (986011, 'monthly', 'ORG', 'Monthly', 'monthly', 'ACTIVE', 12.50, NULL, 'ADMIN'),
                       (986012, 'unused', 'ORG', 'Unused', 'unused', 'SUSPENDED', NULL, 'UPGRADE', NULL),
                       (986013, 'gone', 'ORG', 'Gone', 'gone', 'PURGED', NULL, NULL, NULL);
                INSERT INTO account(id, display_name) VALUES (986014, 'Personal owner');
                INSERT INTO workspace(id, account_login, account_type, display_name, slug, status, kind,
                        personal_account_id, monthly_llm_budget_unlimited_origin, monthly_byo_llm_budget_usd)
                VALUES (986014, 'private', 'USER', 'Private', 'me--abcdefghijklmnop', 'ACTIVE', 'PERSONAL',
                        986014, 'UPGRADE', 4.25);
                INSERT INTO instance_llm_settings(id,allow_workspace_connections,personal_monthly_budget_usd,personal_account_monthly_budget_usd)
                VALUES (1,true,100,5) ON CONFLICT (id) DO UPDATE SET personal_monthly_budget_usd=100,personal_account_monthly_budget_usd=5;
                INSERT INTO llm_budget(purse, monthly_usd, origin, version) VALUES ('INSTALLATION', 25, 'ADMIN', 3)
                ON CONFLICT (purse) DO UPDATE SET monthly_usd=25, origin='ADMIN', version=3;
                INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,model_kind,pricing_state,
                    initial_pricing_state,funding_source,call_state,cost_usd,cost_bound_usd,started_at,occurred_at,settle_after)
                SELECT gen_random_uuid(), ws, source, source, gen_random_uuid(),'CHAT',price,price,funding,state,cost,bound,at_time,at_time,
                       CASE WHEN state = 'OPEN' THEN now() + interval '1 minute' END
                FROM (VALUES
                    (986011,'MENTOR_ATTEMPT','PRICED','INSTANCE','ENDED',1.25,NULL,now()),
                    (986011,'MENTOR_ATTEMPT','PRICED','INSTANCE','ENDED',9.00,NULL,now() - interval '2 months'),
                    (986011,'MENTOR_ATTEMPT','PRICED','INSTANCE','OPEN',0,2.50,now()),
                    (986011,'PROBE','UNPRICED','WORKSPACE','ENDED',NULL,NULL,now()),
                    (NULL,'PROBE','PRICED','INSTANCE','ENDED',0.10,NULL,now()),
                    (NULL,'PERSONAL_CONVERSATION','UNPRICED','INSTANCE','SETTLED',NULL,0.20,now())
                ) calls(ws,source,price,funding,state,cost,bound,at_time)
                """);
        // As in an upgrade: the login that owns the schema is no superuser.
        PostgreSQLTestContainer.applyDatabaseRoles("monthly_budget_upgrade");
        var owner = PostgreSQLTestContainer.asOwner(db);
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        assertThat(PracticeMigrationFixture.column(db, """
                SELECT concat_ws('/', coalesce(workspace_id,0), purse, coalesce(monthly_usd::text,'-'), coalesce(origin,'-'),
                    coalesce(account_limit_usd::text,'-'), confirmed_usd, upper_bound_usd, open_usd, unmeasured_calls, unknown_calls)
                FROM llm_budget ORDER BY workspace_id NULLS FIRST, purse
                """))
                .containsExactly(
                        "0/INSTALLATION/25.00/ADMIN/-/0.100000/0.000000/0.000000/0/0",
                        "0/PERSONAL/100.00/-/5.00/0.000000/0.200000/0.000000/1/0",
                        // The upgrade ends the open call: its upper bound still counts, and nothing is open.
                        "986011/INSTANCE/12.50/-/-/1.250000/2.500000/0.000000/1/0",
                        "986011/WORKSPACE/-/ADMIN/-/0.000000/0.000000/0.000000/0/1",
                        "986012/INSTANCE/-/UPGRADE/-/0.000000/0.000000/0.000000/0/0",
                        "986012/WORKSPACE/-/-/-/0.000000/0.000000/0.000000/0/0",
                        "986014/INSTANCE/-/UPGRADE/-/0.000000/0.000000/0.000000/0/0",
                        "986014/WORKSPACE/4.25/-/-/0.000000/0.000000/0.000000/0/0");
        PracticeMigrationFixture.execute(db, """
                INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,model_kind,pricing_state,
                    initial_pricing_state,funding_source,call_state,cost_usd,started_at,occurred_at)
                VALUES (gen_random_uuid(),986013,'MENTOR_ATTEMPT','MENTOR_ATTEMPT',gen_random_uuid(),'CHAT','PRICED',
                    'PRICED','INSTANCE','ENDED',0.10,now(),now())
                """);
        assertThat(PracticeMigrationFixture.column(db, "SELECT purse FROM llm_budget WHERE workspace_id=986013"))
                .isEmpty();
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        db, "UPDATE llm_budget SET workspace_id = 986012 WHERE purse = 'PERSONAL'"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_llm_budget_purse");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        db, "INSERT INTO llm_budget(id,purse,version) VALUES(gen_random_uuid(),'INSTALLATION',0)"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_llm_budget_purse");
        PracticeMigrationFixture.execute(db, "DELETE FROM workspace WHERE id = 986012");
        assertThat(PracticeMigrationFixture.column(db, "SELECT purse FROM llm_budget WHERE workspace_id=986012"))
                .isEmpty();
    }
}
