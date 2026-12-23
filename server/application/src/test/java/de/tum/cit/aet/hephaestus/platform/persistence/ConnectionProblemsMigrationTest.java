package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ConnectionProblemsMigrationTest {
    private static final String CHANGELOG = "-connections-problem.xml";
    private static final String EARLIER = """
        SELECT coalesce(attention_problem, '-') || ' ' || coalesce(config ->> 'webhooksRefusedAt', '-') || ' '
            || coalesce(config ->> 'webhookFailure', '-')
        FROM connection WHERE id BETWEEN 971601 AND 971605 ORDER BY id
        """;

    private static final String OF_THE_OPERATOR = """
        SELECT prosrc FROM pg_proc
        WHERE oid = 'public.report_of_the_operator()'::regprocedure
        """;

    @Test
    void shouldKeepEachStoredProblemAndBringBackTheFirstOnRollback() throws Exception {
        String name = "connection_problems_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            SELECT id, 'problems-' || id, 'Problems', 'problems', 'ORG', 'ACTIVE'
            FROM generate_series(971601, 971605) AS id;
            INSERT INTO connection(id, workspace_id, kind, instance_key, state, config, server_url, origin,
                                   gitlab_group_id, attention_problem, attention_revision)
            SELECT id, id, kind, id::text, 'ACTIVE', jsonb_build_object('mode', kind) || extra,
                'https://gitlab.com', 'https://gitlab.com', CASE kind WHEN 'GITLAB' THEN id END, problem, 4
            FROM (VALUES
                (971601, 'GITLAB', '{"webhooksRefusedAt":"2026-11-15T12:00:00Z","webhookFailure":null}'::jsonb,
                    'CREDENTIAL_REVOKED'),
                (971602, 'GITLAB', '{"webhooksRefusedAt":"2026-11-15T12:00:00Z"}', 'WEBHOOK_UNAVAILABLE'),
                (971603, 'GITLAB', '{"webhookFailure":"HTTP_ERROR"}', 'CREDENTIAL_EXPIRING'),
                (971604, 'GITLAB', '{"webhooksRefusedAt":null,"webhookFailure":null}', NULL),
                (971605, 'OUTLINE', '{}', 'CREDENTIAL_REVOKED')) AS stored(id, kind, extra, problem);
            INSERT INTO repository_to_monitor(id, workspace_id, generated_paths, name_with_owner, native_id)
            VALUES (971611, 971601, '[]', 'group/refused', 42), (971613, 971603, '[]', 'group/expiring', 42);
            """);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO event_publication(id, listener_id, event_type, serialized_event, publication_date)
            SELECT gen_random_uuid(), 'problems-test', 'alert',
                '{"connectionId":971601,"problem":"' || problem || '","recovered":false}', now()
            FROM unnest(ARRAY['CREDENTIAL_REVOKED', 'CREDENTIAL_EXPIRING']) AS problem;
            INSERT INTO agent_action(id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                                     max_attempts, next_attempt_at, created_at, updated_at)
            SELECT gen_random_uuid(), 'EMAIL', 'problems-test:' || problem, 'problems-test:' || problem,
                'v0:' || gen_random_uuid(), 'ADMITTED', jsonb_build_object('kind', 'WORKSPACE_ALERT', 'event',
                    jsonb_build_object('accountId', 1, 'change', jsonb_build_object('problem', problem))),
                3, now(), now(), now()
            FROM unnest(ARRAY['CREDENTIAL_REVOKED', 'CREDENTIAL_EXPIRING']) AS problem
            """);
        PracticeMigrationFixture.execute(owner, """
            CREATE FUNCTION public.report_of_the_operator() RETURNS bigint LANGUAGE sql AS $$
                -- Before attention_problem: c.problems -> 'CREDENTIAL_REFUSED' IS NULL
                SELECT count(*) FROM public.workspace
            $$
            """);
        var ofTheOperator = PracticeMigrationFixture.column(owner, OF_THE_OPERATOR);
        var earlier = PracticeMigrationFixture.column(owner, EARLIER);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT problems::text FROM connection WHERE id BETWEEN 971601 AND 971605 ORDER BY id"))
                    .containsExactly(
                            "{\"CREDENTIAL_REFUSED\": {\"since\": null, \"revision\": 4}, \"WEBHOOK_UNAVAILABLE\":"
                                    + " {\"since\": \"2026-11-15T12:00:00Z\", \"revision\": 4}}",
                            "{\"WEBHOOK_UNAVAILABLE\": {\"since\": \"2026-11-15T12:00:00Z\", \"revision\": 4}}",
                            "{\"WEBHOOK_HTTP_ERROR\": {\"since\": null, \"revision\": 4},"
                                    + " \"CREDENTIAL_EXPIRING\": {\"since\": null, \"revision\": 4}}",
                            "{}",
                            "{\"CREDENTIAL_REFUSED\": {\"since\": null, \"revision\": 4}}");
            assertThat(PracticeMigrationFixture.column(owner, """
                SELECT count(*)::text FROM connection
                WHERE id BETWEEN 971601 AND 971605 AND config::text LIKE '%webhook%'
                """)).containsExactly("0");
            // The move changes no proof, and the sync of the refused connection stays stopped.
            assertThat(proofs(owner)).containsExactly("CREDENTIAL_REVOKED", "AWAITING_READERS");
            for (String refused : List.of(
                    "{\"UNKNOWN\":{\"revision\":1}}",
                    "{\"CREDENTIAL_REFUSED\":null}",
                    "{\"CREDENTIAL_REFUSED\":{}}",
                    "{\"CREDENTIAL_REFUSED\":4}",
                    "{\"CREDENTIAL_REFUSED\":[{\"revision\":4}]}",
                    "{\"CREDENTIAL_REFUSED\":{\"revision\":null}}",
                    "{\"CREDENTIAL_REFUSED\":{\"revision\":\"4\"}}",
                    "{\"CREDENTIAL_EXPIRING\":{\"revision\":4},\"CREDENTIAL_REFUSED\":null}",
                    "[]")) {
                assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                                owner, "UPDATE connection SET problems = '" + refused + "' WHERE id = 971604"))
                        .as(refused)
                        .hasStackTraceContaining("ck_connection_problems");
            }
            assertThat(queuedAlerts(owner)).containsExactly("CREDENTIAL_EXPIRING", "CREDENTIAL_REFUSED");
            assertThat(outboxAlerts(owner)).containsExactly("CREDENTIAL_EXPIRING", "CREDENTIAL_REFUSED");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            owner,
                            "UPDATE agent_action SET payload = '{}' WHERE idempotency_key LIKE 'problems-test:%'"))
                    .as("the guard of the outbox works again")
                    .hasStackTraceContaining("an action payload changes only");
            // None of our functions still reads the removed column, and the one of the operator is as it was.
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT proname::text FROM pg_proc WHERE prosrc LIKE '%attention_problem%'"))
                    .containsExactly("report_of_the_operator");
            assertThat(PracticeMigrationFixture.column(owner, OF_THE_OPERATOR)).isEqualTo(ofTheOperator);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, EARLIER)).isEqualTo(earlier);
            assertThat(PracticeMigrationFixture.column(owner, OF_THE_OPERATOR)).isEqualTo(ofTheOperator);
            assertThat(proofs(owner)).containsExactly("CREDENTIAL_REVOKED", "AWAITING_READERS");
            assertThat(queuedAlerts(owner)).containsExactly("CREDENTIAL_EXPIRING", "CREDENTIAL_REVOKED");
            assertThat(outboxAlerts(owner)).containsExactly("CREDENTIAL_EXPIRING", "CREDENTIAL_REVOKED");
        }
    }

    private static List<@Nullable String> queuedAlerts(TestDatabase owner) {
        return PracticeMigrationFixture.column(owner, """
            SELECT serialized_event::jsonb ->> 'problem' FROM event_publication
            WHERE listener_id = 'problems-test' ORDER BY 1
            """);
    }

    private static List<@Nullable String> outboxAlerts(TestDatabase owner) {
        return PracticeMigrationFixture.column(owner, """
            SELECT payload #>> '{event,change,problem}' FROM agent_action
            WHERE idempotency_key LIKE 'problems-test:%' ORDER BY 1
            """);
    }

    private static List<@Nullable String> proofs(TestDatabase owner) {
        return PracticeMigrationFixture.column(
                owner, "SELECT proof_reason FROM repository_to_monitor WHERE id IN (971611, 971613) ORDER BY id");
    }
}
