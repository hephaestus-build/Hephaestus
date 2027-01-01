package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.organizations.organization.OrganizationEntries;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class OrganizationIsolationDatabaseTest {
    @Test
    void shouldRefuseAConnectionOrItemFromAnotherOrganizationsServerEvenForTheSchemaOwner() {
        var database = TestDatabaseCleanup.createMigratedDatabase("organization_links");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        var a = organization(owner, "one.example.test");
        var b = organization(owner, "two.example.test");
        owner.update(
                "INSERT INTO item(workspace_id,kind,server_id,source_tool,native_id) VALUES (?, 'github.repository', ?, 'GITHUB', '123')",
                a.workspace(),
                a.server());
        refuse(owner, "UPDATE connection SET server_id = ? WHERE workspace_id = ?", b.server(), a.workspace());
        String insertItem =
                "INSERT INTO item(workspace_id,kind,server_id,source_tool,native_id) VALUES (?, 'github.repository', ?, 'GITHUB', '456')";
        refuse(owner, insertItem, a.workspace(), b.server());
        String insertEvent = """
                INSERT INTO provider_event(organization_id,workspace_id,server_id,provider,subject,scope_key,delivery_key,
                                           payload,state,attempt,failures,lease_epoch)
                VALUES (?,?,?,'github','github.a.b.issue','test',gen_random_uuid()::text,'','QUEUED',0,0,0)
                """;
        refuse(owner, insertEvent, a.id(), a.workspace(), b.server());
        refuse(owner, insertEvent.replace("VALUES (?,?,?", "VALUES (?,NULL,?"), a.id(), b.server());
        owner.update(insertEvent, a.id(), a.workspace(), a.server());
        String insertCopy = """
                INSERT INTO feedback_copy_location(workspace_id, copy_id, locator, recorded_at, provider_type, server_id, subject)
                VALUES (?,gen_random_uuid(),'copy',now(),'GITHUB',?,'42')
                """;
        refuse(owner, insertCopy, a.workspace(), b.server());
        refuse(owner, insertCopy.replace("'GITHUB'", "'GITLAB'"), a.workspace(), a.server());
        assertThatThrownBy(() -> owner.update("""
                INSERT INTO integration_server(organization_id,workspace_id,type,server_url)
                SELECT organization_id,id,'GITHUB','https://github.com' FROM workspace WHERE id=?
                """, a.workspace()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("uq_integration_server");
        long workspaceServer = insert(owner, """
                INSERT INTO integration_server(organization_id,workspace_id,type,server_url)
                SELECT organization_id,id,'GITHUB','https://enterprise.example.test' FROM workspace WHERE id=? RETURNING id
                """, a.workspace());
        long another = insert(owner, """
                INSERT INTO workspace(organization_id, display_name, slug, status, created_at)
                VALUES (?, 'Another', 'another', 'ACTIVE', now()) RETURNING id
                """, a.id());
        owner.update("UPDATE connection SET server_id = ? WHERE workspace_id = ?", workspaceServer, a.workspace());
        assertThat(owner.queryForList(
                        "SELECT server_id FROM active_connection WHERE workspace_id=? AND kind='GITHUB'",
                        Long.class,
                        a.workspace()))
                .containsExactly(workspaceServer);
        owner.update(insertItem, a.workspace(), workspaceServer);
        refuse(owner, insertItem, another, workspaceServer);
        refuse(owner, insertEvent, a.id(), another, workspaceServer);
        refuse(owner, insertCopy, another, workspaceServer);
        refuse(owner, """
                INSERT INTO connection(workspace_id,server_id,kind,credentials_associated_data,state,config,origin,server_url)
                VALUES (?,?,'GITHUB',gen_random_uuid()::text,'ACTIVE','{"mode":"GITHUB_PAT"}','https://github.com','https://github.com')
                """, another, workspaceServer);
    }

    @Test
    void shouldRefuseARecordThatNamesAnAccountOfAnotherOrganizationEvenForTheSchemaOwner() {
        var owner =
                PostgreSQLTestContainer.ownerJdbc(TestDatabaseCleanup.createMigratedDatabase("organization_accounts"));
        var a = organization(owner, "one.example.test");
        var b = organization(owner, "two.example.test");
        var records = List.of("""
                INSERT INTO workspace(organization_id, personal_account_id, kind, display_name, slug, status,
                                      account_login, account_type)
                VALUES (?, ?, 'PERSONAL', 'Sam', 'me--aaaaaaaaaaaaaaaa', 'ACTIVE', 'sam', 'USER')
                """, """
                INSERT INTO host_pairing(organization_id, approved_account_id, id, code_hash, code_challenge, status,
                                         created_at, expires_at, code_choices, client_kind, device_label)
                VALUES (?, ?, gen_random_uuid(), 'hash', 'challenge', 'APPROVED', now(), now(),
                        'BCDFGHJK,BCDFGHJK,BCDFGHJK', 'MCP_CLIENT', 'Laptop')
                """, """
                INSERT INTO consent_decision(organization_id, account_id, purpose, granted, mechanism, notice_version,
                                             occurred_at)
                VALUES (?, ?, 'TERMS_ACCEPTANCE', true, 'ACCOUNT_SETTINGS', '1', now())
                """, """
                INSERT INTO passkey_challenge(organization_id, account_id, id, expires_at, options_json, purpose, token_id)
                VALUES (?, ?, gen_random_uuid(), now(), '{}', 'REGISTER', gen_random_uuid())
                """);
        for (var record : records) {
            refuse(owner, record, b.id(), a.account());
            owner.update(record, a.id(), a.account());
        }
    }

    @Test
    void shouldPreviewAndEraseOnlyThisOrganizationsCopiesAndCasesEvenWhenTheOtherCaseHasATrial() {
        var database = TestDatabaseCleanup.createMigratedDatabase("organization_cases");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        var a = organization(owner, "one.example.test");
        var b = organization(owner, "two.example.test");
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        long copyA = trial(owner, a, first);
        long copyB = trial(owner, b, second);
        String identities = """
                [{"providerType":"GITHUB","serverId":%d,"subject":"321"},
                 {"providerType":"GITHUB","serverId":%d,"subject":"321"}]
                """.formatted(a.server(), b.server());
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            var tx = new TransactionTemplate(new JdbcTransactionManager(source));
            tx.executeWithoutResult(status -> {
                bind(jdbc, "hephaestus.organization_id", a.id());
                assertThat(jdbc.queryForList(
                                "SELECT id FROM person_feedback_copy_locations(CAST(? AS jsonb))",
                                Long.class,
                                identities))
                        .containsExactly(copyA);
                assertThat(jdbc.queryForList(
                                "SELECT id FROM person_evaluation_cases(NULL, CAST(? AS jsonb), '{}', '[]')",
                                UUID.class,
                                identities))
                        .containsExactly(first);
                assertThat(jdbc.queryForList("SELECT workspace_id FROM evaluation_owners()", Long.class))
                        .containsExactly(a.workspace());
                // Erasure retries if any trial is absent from the rows it can lock through row security.
                var locked = jdbc.queryForList("""
                        SELECT r.id FROM review r
                        JOIN evaluation_case_reviews(ARRAY[?,?]) c ON r.workspace_id=c.workspace_id AND r.id=c.review_id
                        ORDER BY r.id FOR UPDATE OF r
                        """, UUID.class, first, second);
                assertThat(locked).hasSize(1);
                assertThat(jdbc.queryForList(
                                "SELECT review_id FROM evaluation_case_reviews(ARRAY[?,?])", UUID.class, first, second))
                        .containsExactlyElementsOf(locked);
                assertThat(jdbc.queryForObject(
                                "SELECT erase_evaluation_case_sources(?, NULL, NULL)", Long.class, b.workspace()))
                        .isZero();
                assertThat(jdbc.queryForObject(
                                "SELECT erase_evaluation_cases(?, ARRAY[?])", Long.class, b.workspace(), second))
                        .isZero();
                assertThat(jdbc.queryForObject(
                                "SELECT erase_person_feedback_copy_locations(CAST(? AS jsonb), ARRAY[?,?])",
                                Long.class,
                                identities,
                                copyA,
                                copyB))
                        .isOne();
                assertThat(jdbc.queryForObject(
                                "SELECT erase_evaluation_cases(?, ARRAY[?])", Long.class, a.workspace(), first))
                        .isOne();
                assertThat(jdbc.queryForList(
                                "SELECT workspace_id FROM evaluation_case_reviews(ARRAY[?,?])",
                                Long.class,
                                first,
                                second))
                        .isEmpty();
            });
        }
        assertThat(owner.queryForList("SELECT id FROM feedback_copy_location", Long.class))
                .containsExactly(copyB);
        assertThat(owner.queryForList("SELECT id FROM evaluation_case", UUID.class))
                .containsExactly(second);
        assertThat(owner.queryForList("SELECT saved_case_id FROM review WHERE saved_case_id IS NOT NULL", UUID.class))
                .containsExactly(second);
    }

    private static long trial(JdbcTemplate owner, Customer customer, UUID capture) {
        long item = insert(owner, """
                INSERT INTO item(workspace_id,kind,server_id,source_tool,native_id)
                VALUES (?, 'github.pull_request', ?, 'GITHUB', '123') RETURNING id
                """, customer.workspace(), customer.server());
        owner.update("""
                INSERT INTO evaluation_case(id,workspace_id,account_id,item_id,item_version,captured_at,dependencies)
                VALUES(?,?,?,?,'1',now(),CAST(? AS jsonb))
                """, capture, customer.workspace(), customer.account(), item, """
                {"kind":"github.pull_request","identities":[{"providerType":"GITHUB","serverId":%d,"subject":"321"}],
                 "repositories":[],"roles":[],"writers":[]}
                """.formatted(customer.server()));
        owner.update("""
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,requested_by_id,status,
                                   ordered_at,version_kind,audience,saved_case_id)
                VALUES(gen_random_uuid(),?,?,'github.pull_request','TRIAL','1','TRIAL',?,'RUNNING',now(),
                       'ITEM_REVISION','OPERATIONAL',?)
                """, customer.workspace(), item, customer.account(), capture);
        return insert(owner, """
                INSERT INTO feedback_copy_location(workspace_id,copy_id,locator,recorded_at,provider_type,server_id,subject)
                VALUES (?,gen_random_uuid(),'copy',now(),'GITHUB',?,'321') RETURNING id
                """, customer.workspace(), customer.server());
    }

    @Test
    void shouldKeepTheChannelOnItsOwnServerAfterDisconnect() {
        var database = TestDatabaseCleanup.createMigratedDatabase("channel_server");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        var a = organization(owner, "one.example.test");
        long server = insert(owner, """
                INSERT INTO integration_server(organization_id,type,server_url)
                VALUES (?, 'SLACK', 'https://slack.com') RETURNING id
                """, a.id());
        long source = insert(owner, """
                WITH app AS (
                    INSERT INTO integration_app(id,organization_id,workspace_id,server_id,native_app_id,
                                                signing_secret,client_id,client_secret,scopes,version)
                    VALUES(gen_random_uuid(),?,?,?,'A1','sealed','test','sealed','read',1)
                    RETURNING id,workspace_id,server_id
                )
                INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,config,origin,
                                       server_id,app_id,provider_team_id)
                SELECT workspace_id,'SLACK',gen_random_uuid()::text,'ACTIVE','{"mode":"SLACK"}',
                       'https://slack.com',server_id,id,'T1' FROM app RETURNING id
                """, a.id(), a.workspace(), server);
        long channel = insert(owner, """
                INSERT INTO slack.channel(workspace_id,connection_id,server_id,slack_team_id,slack_channel_id)
                SELECT workspace_id,connection_id,server_id,provider_team_id,'C1' FROM active_connection
                WHERE workspace_id=? AND connection_id=? RETURNING id
                """, a.workspace(), source);
        refuse(owner, "UPDATE slack.channel SET server_id=? WHERE id=?", a.server(), channel);
        owner.update("UPDATE connection SET state='DISCONNECTED' WHERE id=?", source);
        assertThat(owner.queryForObject("SELECT server_id FROM slack.channel WHERE id=?", Long.class, channel))
                .isEqualTo(server);
    }

    @Test
    void shouldShowOnlyActiveConnectionsAcrossToolsWithoutTheirCredentials() {
        var database = TestDatabaseCleanup.createMigratedDatabase("active_connections");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        var a = organization(owner, "one.example.test");
        long server = insert(owner, """
                INSERT INTO integration_server(organization_id,type,server_url)
                VALUES (?, 'FIGMA', 'https://www.figma.com') RETURNING id
                """, a.id());
        long fileSource = insert(owner, """
                INSERT INTO connection(workspace_id,server_id,kind,credentials_associated_data,state,config,origin)
                VALUES (?,?,'FIGMA',gen_random_uuid()::text,'ACTIVE','{"mode":"FIGMA"}','https://www.figma.com')
                RETURNING id
                """, a.workspace(), server);
        assertThat(owner.queryForList(
                        "SELECT kind FROM active_connection WHERE workspace_id=?", String.class, a.workspace()))
                .containsExactlyInAnyOrder("GITHUB", "FIGMA");
        assertThat(owner.queryForMap(
                        "SELECT * FROM active_connection WHERE workspace_id=? AND connection_id=?",
                        a.workspace(),
                        fileSource))
                .containsEntry("server_id", server)
                .containsOnlyKeys(
                        "workspace_id",
                        "server_id",
                        "connection_id",
                        "kind",
                        "app_id",
                        "provider_team_id",
                        "lifecycle_generation",
                        "credentials_generation",
                        "repository_access_generation",
                        "repository_access_changed_at",
                        "sync_problem");
        owner.update(
                "UPDATE connection SET state='DISCONNECTED' WHERE workspace_id=? AND id=?", a.workspace(), fileSource);
        assertThat(owner.queryForList(
                        "SELECT kind FROM active_connection WHERE workspace_id=?", String.class, a.workspace()))
                .containsExactly("GITHUB");
    }

    @Test
    void shouldKeepTheSamePersonAndProjectSeparateOnTwoHosts() {
        var database = TestDatabaseCleanup.createMigratedDatabase("organization_isolation");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        var a = organization(owner, "one.example.test");
        var b = organization(owner, "two.example.test");
        assertThat(a.account()).isNotEqualTo(b.account());
        assertThat(a.workspace()).isNotEqualTo(b.workspace());
        assertThat(a.server()).isNotEqualTo(b.server());
        assertThat(a.repository()).isNotEqualTo(b.repository());

        // Use the schema owner so row policies cannot hide a missing foreign key.
        refuse(owner, "UPDATE membership SET account_id = ? WHERE workspace_id = ?", b.account(), a.workspace());
        refuse(owner, "UPDATE membership SET workspace_id = ? WHERE account_id = ?", b.workspace(), a.account());
        refuse(owner, "UPDATE identity SET server_id = ? WHERE account_id = ?", b.server(), a.account());
        refuse(owner, "UPDATE identity SET account_id = ? WHERE server_id = ?", b.account(), a.server());
        refuse(owner, "UPDATE membership SET organization_id = ? WHERE account_id = ?", b.id(), a.account());
        refuse(owner, "UPDATE identity SET organization_id = ? WHERE account_id = ?", b.id(), a.account());
        refuse(owner, "UPDATE login_provider SET app_id = ? WHERE server_id = ?", b.app(), a.server());
        refuse(owner, "UPDATE integration_app SET server_id = ? WHERE id = ?", b.server(), a.app());
        refuse(owner, "UPDATE integration_server SET workspace_id = ? WHERE id = ?", b.workspace(), a.server());

        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            var tx = new TransactionTemplate(new JdbcTransactionManager(source));
            var jobs = new OrganizationEntries(JdbcClient.create(jdbc));
            var checks = new SoftAssertions();
            for (var customer : List.of(a, b)) {
                var other = customer.equals(a) ? b : a;
                tx.executeWithoutResult(status -> {
                    bind(jdbc, "hephaestus.organization_id", customer.id());
                    checks.assertThat(jobs.workspaces(customer.id())).containsExactly(customer.workspace());
                    checks.assertThat(jobs.workspaces(other.id())).isEmpty();
                    bind(jdbc, "hephaestus.owner_account", customer.account());
                    bind(jdbc, "hephaestus.owner_workspace", customer.workspace());
                    checks.assertThat(jdbc.queryForList(
                                    "SELECT id FROM github.repository WHERE native_id = 123 AND name_with_owner = 'course/editor'",
                                    Long.class))
                            .containsExactly(customer.repository());
                    checks.assertThat(jdbc.queryForList(
                                    "SELECT id FROM git_repository WHERE native_id = 123", Long.class))
                            .containsExactly(customer.repository());
                    checks.assertThat(jdbc.update(
                                    "UPDATE github.repository SET description = 'Renamed' WHERE id = ?",
                                    other.repository()))
                            .isZero();
                    checks.assertThat(jdbc.queryForList(
                                    "SELECT id FROM account WHERE display_name ILIKE '%sam%'", Long.class))
                            .containsExactly(customer.account());
                    checks.assertThat(jdbc.queryForList("SELECT id FROM workspace WHERE slug='project'", Long.class))
                            .containsExactly(customer.workspace());
                    checks.assertThat(jdbc.queryForList(
                                    "SELECT workspace_id FROM workspace_slug_history WHERE old_slug='before'",
                                    Long.class))
                            .containsExactly(customer.workspace());
                    checks.assertThat(jdbc.queryForList("SELECT account_id FROM membership", Long.class))
                            .containsExactly(customer.account());
                    checks.assertThat(jdbc.queryForList(
                                    "SELECT id FROM integration_server WHERE server_url='https://github.com'",
                                    Long.class))
                            .containsExactly(customer.server());
                    checks.assertThat(jdbc.queryForList(
                                    "SELECT account_id FROM identity WHERE provider_user_key='321'", Long.class))
                            .containsExactly(customer.account());
                    checks.assertThat(jdbc.queryForList(
                                    "SELECT app_id FROM login_provider WHERE registration_id='github'", UUID.class))
                            .containsExactly(customer.app());
                    checks.assertThat(jdbc.queryForList(
                                    "SELECT id FROM integration_app WHERE organization_id IS NOT NULL", UUID.class))
                            .containsExactly(customer.app());
                    checks.assertThat(jdbc.queryForObject("SELECT count(*) FROM account", Long.class))
                            .isEqualTo(1L);
                    checks.assertThat(jdbc.update(
                                    "UPDATE account SET display_name = 'Renamed' WHERE id = ?", other.account()))
                            .isZero();
                    checks.assertThat(jdbc.queryForList("SELECT account_id FROM account_export", Long.class))
                            .as("export")
                            .containsExactly(customer.account());
                    checks.assertThat(jdbc.queryForList("SELECT account_id FROM issued_jwt", Long.class))
                            .as("sessions")
                            .containsExactly(customer.account());
                    checks.assertThat(jdbc.queryForList("SELECT account_id FROM passkey_credential", Long.class))
                            .as("passkeys")
                            .containsExactly(customer.account());
                    checks.assertThat(jdbc.queryForList(
                                    "SELECT account_id FROM auth_event WHERE event_type = 'LOGIN'", Long.class))
                            .as("audit")
                            .containsExactly(customer.account());
                    checks.assertThat(jdbc.queryForList(
                                    "SELECT workspace_id FROM sync_job WHERE status = 'PENDING'", Long.class))
                            .as("jobs")
                            .containsExactly(customer.workspace());
                    bind(jdbc, "hephaestus.owner_account", other.account());
                    checks.assertThat(jdbc.queryForList("SELECT account_id FROM account_export", Long.class))
                            .as("foreign export owner")
                            .isEmpty();
                    status.setRollbackOnly();
                });
                checks.assertThat(jdbc.queryForList("SELECT id FROM account", Long.class))
                        .as("unbound connection")
                        .isEmpty();
            }
            checks.assertAll();

            var first = new OrganizationContext(a.id(), "one.example.test", false);
            var second = new OrganizationContext(b.id(), "two.example.test", false);
            assertThat(jobs.active()).containsExactly(first, second);
            assertThat(jobs.active(b.id())).contains(second);
            owner.update("UPDATE organization SET state = 'SUSPENDED' WHERE id = ?", b.id());
            assertThat(jobs.active(b.id())).isEmpty();
            assertThat(jobs.active()).containsExactly(first);
            assertThat(jobs.require(b.id())).isEqualTo(second);
            assertThat(jobs.all()).containsExactly(first, second);
        }
    }

    private static void bind(JdbcTemplate jdbc, String setting, long value) {
        jdbc.queryForObject("SELECT set_config(?, ?, true)", String.class, setting, Long.toString(value));
    }

    private static void refuse(JdbcTemplate owner, String sql, Object... args) {
        assertThatThrownBy(() -> owner.update(sql, args))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23503"));
    }

    private static Customer organization(JdbcTemplate owner, String host) {
        long id = insert(owner, "INSERT INTO organization(name, host) VALUES ('Course', ?) RETURNING id", host);
        var project = OrganizationProject.create(owner, id);
        long account = project.account();
        long workspace = project.workspace();
        long server = project.server();
        var app = UUID.randomUUID();
        owner.update("""
                INSERT INTO integration_app(id,organization_id,server_id,client_id,client_secret,scopes,version)
                VALUES (?,?,?,'client','sealed','read:user',0)
                """, app, id, server);
        owner.update("""
                INSERT INTO login_provider(organization_id,server_id,app_id,registration_id,type,display_name,base_url,enabled,seeded_from_env)
                VALUES (?,?,?,'github','GITHUB','GitHub','https://github.com',true,false)
                """, id, server, app);
        owner.update(
                "INSERT INTO workspace_slug_history(organization_id,workspace_id,old_slug,changed_at) VALUES (?,?,'before',now())",
                id,
                workspace);
        var tx = new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(owner.getDataSource())));
        tx.executeWithoutResult(status -> {
            bind(owner, "hephaestus.organization_id", id);
            bind(owner, "hephaestus.owner_account", account);
            bind(owner, "hephaestus.owner_workspace", workspace);
            owner.update("INSERT INTO account_export(account_id) VALUES (?)", account);
            owner.update(
                    "INSERT INTO issued_jwt(jti,account_id,expires_at) VALUES (gen_random_uuid(),?,now()+interval '1 hour')",
                    account);
            owner.update(
                    "INSERT INTO passkey_credential(id,record_json,account_id) VALUES (?, '{}', ?)",
                    UUID.randomUUID().toString(),
                    account);
            owner.update("INSERT INTO auth_event(account_id,event_type,result) VALUES (?,'LOGIN','SUCCESS')", account);
            long connection = insert(owner, """
                    INSERT INTO connection(workspace_id,server_id,kind,credentials_associated_data,state,config,origin,server_url)
                    SELECT w.id, s.id,'GITHUB',gen_random_uuid()::text,'ACTIVE','{"mode":"GITHUB_PAT"}',s.server_url,s.server_url
                    FROM workspace w JOIN integration_server s ON s.organization_id=w.organization_id AND s.workspace_id IS NULL
                    WHERE w.id=? RETURNING id
                    """, workspace);
            owner.update(
                    "INSERT INTO sync_job(workspace_id,connection_id,kind,type,trigger_source) VALUES (?,?,'GITHUB','INITIAL','SCHEDULED')",
                    workspace,
                    connection);
        });
        return new Customer(id, account, workspace, server, app, project.repository());
    }

    private static long insert(JdbcTemplate owner, String statement, Object... values) {
        return Objects.requireNonNull(owner.queryForObject(statement, Long.class, values));
    }

    private record Customer(long id, long account, long workspace, long server, UUID app, long repository) {}
}
