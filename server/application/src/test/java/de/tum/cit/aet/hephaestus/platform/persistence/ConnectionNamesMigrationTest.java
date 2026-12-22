package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.EncryptionContext;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** The tables, columns and stored values of Connections get their final names. Each row, right and rule stays. */
@Tag("database")
class ConnectionNamesMigrationTest {
    private static final String CHANGELOG = "-refactor-connection-names.xml";

    /**
     * Each column, constraint, index, trigger, policy and function with its definition. The number that PostgreSQL adds
     * to a taken name, and whether the check of the append-only log is validated, do not come back with a rollback.
     */
    private static final String SCHEMA = """
            SELECT concat_ws(' ', 'column', table_name, column_name, data_type, is_nullable, column_default)
              FROM information_schema.columns WHERE table_schema = 'public'
            UNION ALL SELECT concat_ws(' ', 'constraint', conrelid::regclass, regexp_replace(conname, '_not_null[0-9]+$', '_not_null'),
                                       replace(pg_get_constraintdef(oid), ' NOT VALID', ''))
              FROM pg_constraint WHERE connamespace = 'public'::regnamespace
            UNION ALL SELECT concat_ws(' ', 'index', tablename, indexdef) FROM pg_indexes WHERE schemaname = 'public'
            UNION ALL SELECT concat_ws(' ', 'trigger', t.tgenabled, pg_get_triggerdef(t.oid)) FROM pg_trigger AS t
              JOIN pg_class AS c ON c.oid = t.tgrelid
              WHERE c.relnamespace = 'public'::regnamespace AND NOT t.tgisinternal
            UNION ALL SELECT concat_ws(' ', 'policy', tablename, policyname, roles, cmd, qual, with_check)
              FROM pg_policies WHERE schemaname = 'public'
            UNION ALL SELECT concat_ws(' ', 'function', oid::regprocedure, prosecdef, proconfig, proacl,
                                       regexp_replace(prosrc, '\\s+', ' ', 'g'))
              FROM pg_proc WHERE pronamespace = 'public'::regnamespace AND prokind = 'f'
            ORDER BY 1
            """;

    /**
     * Each place in the database that still has one of the old names. Two rules of other modules keep theirs: the key of
     * a team, and the kind of a notification.
     */
    private static final String OLD_NAMES = """
            SELECT place FROM (
                SELECT relname::text AS place FROM pg_class WHERE relnamespace = 'public'::regnamespace
                UNION ALL SELECT table_name || '.' || column_name FROM information_schema.columns WHERE table_schema = 'public'
                UNION ALL SELECT conname::text FROM pg_constraint WHERE connamespace = 'public'::regnamespace
                UNION ALL SELECT tgname::text FROM pg_trigger
                UNION ALL SELECT polname::text FROM pg_policy
                UNION ALL SELECT proname || ': ' || prosrc FROM pg_proc WHERE pronamespace = 'public'::regnamespace
            ) AS names
            WHERE place ~ 'provider_resource_repair|connection_provider_repair|github_installation_request|connection_hook|instance_key|team_key|account_kind|teardown|(connection|workspace)\\.(binding_generation|attention_revision|paused_by)'
              AND place NOT IN ('uk_mentor_effect_team_key', 'uk_notification_subscription_account_kind')
            """;

    /** Rows that stand in the tables of Connections and in the stores of other modules when the upgrade starts. */
    private static final String ROWS = """
            INSERT INTO connection (id, workspace_id, kind, instance_key, state, display_name, server_url, origin,
                github_installation_id, gitlab_group_id, slack_team_id, config, attention_revision, binding_generation,
                provider_teardown_requested_at, provider_repair_capture_generation, credentials_rotation_failed_at)
            VALUES (971901, 971901, 'GITHUB', '7', 'ACTIVE', NULL, 'https://github.com', 'https://github.com', 7, NULL, NULL,
                    '{"mode":"GITHUB_APP","orgLogin":"octo"}', 3, 1, NULL, NULL, NULL),
                   (971902, 971901, 'GITHUB', '8', 'UNINSTALLED', 'octo', 'https://github.com', 'https://github.com', NULL, NULL,
                    NULL, '{"mode":"GITHUB_APP","orgLogin":"octo-old"}', 0, 1, '2026-12-03 10:00:00+00', 5, NULL),
                   (971903, 971902, 'GITHUB', 'pat', 'ACTIVE', 'octo', 'https://github.com', 'https://github.com', NULL, NULL, NULL,
                    '{"mode":"GITHUB_PAT"}', 0, 1, NULL, NULL, '2026-12-04 10:00:00+00'),
                   (971904, 971903, 'GITLAB', 'https://gitlab.com:41', 'UNINSTALLED', NULL, 'https://gitlab.com',
                    'https://gitlab.com', NULL, 41, NULL, '{"mode":"GITLAB"}', 0, 1, NULL, NULL, NULL),
                   (971905, 971903, 'GITLAB', 'https://gitlab.com', 'ACTIVE', NULL, 'https://gitlab.com', 'https://gitlab.com',
                    NULL, 41, NULL, '{"mode":"GITLAB"}', 0, 1, NULL, NULL, NULL),
                   (971906, 971904, 'SLACK', 'T1', 'UNINSTALLED', NULL, NULL, 'https://slack.com', NULL, NULL, NULL,
                    '{"mode":"SLACK"}', 0, 4, NULL, NULL, NULL),
                   (971907, 971904, 'SLACK', 'T2', 'ACTIVE', NULL, NULL, 'https://slack.com', NULL, NULL, 'T2', '{"mode":"SLACK"}',
                    0, 6, NULL, NULL, NULL),
                   (971908, 971904, 'OUTLINE', '1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed', 'ACTIVE', NULL, 'https://docs.example',
                    'https://docs.example', NULL, NULL, NULL, '{"mode":"OUTLINE"}', 0, 1, NULL, NULL, NULL),
                   (971909, 971905, 'SLACK', NULL, 'UNINSTALLED', NULL, NULL, 'https://slack.com', NULL, NULL, NULL,
                    '{"mode":"SLACK"}', 0, 1, NULL, NULL, NULL),
                   (971910, 971905, 'OUTLINE', repeat('k', 128), 'UNINSTALLED', NULL, 'https://docs.example',
                    'https://docs.example', NULL, NULL, NULL, '{"mode":"OUTLINE"}', 0, 1, NULL, NULL, NULL);
            INSERT INTO connection_audit (connection_id, workspace_id, event_type, correlation_id, from_state, to_state,
                                          actor_kind, actor_ref, occurred_at)
            VALUES (971904, 971903, 'CONNECT', '1', NULL, 'PENDING', 'SYSTEM', 'scm-connection-provisioner', '2026-11-01 10:00Z'),
                   (971904, 971903, 'SUSPEND', '2', 'ACTIVE', 'SUSPENDED', 'SYSTEM', 'other', '2026-11-02 10:00Z'),
                   (971904, 971903, 'DISCONNECT', '3', 'SUSPENDED', 'UNINSTALLED', 'SYSTEM', NULL, '2026-11-03 10:00Z'),
                   (971904, 971903, 'RECONNECT', '4', 'UNINSTALLED', 'ACTIVE', 'SYSTEM', NULL, '2026-11-04 10:00Z');
            INSERT INTO provider_resource_repair (id, identity_hash, kind, origin, resource_type, parent_id, resource_id, state,
                created_at, updated_at, next_attempt_at, version, attempt_epoch, removal_attempts)
            VALUES ('00000000-0000-4000-8000-000000971901', repeat('a', 64), 'GITLAB', 'https://gitlab.com', 'GROUP_HOOK', '41',
                '5', 'NEEDS_AUTHORIZATION', '2026-12-01Z', '2026-12-01Z', '2026-12-01Z', 0, 0, 1);
            INSERT INTO connection_provider_repair (id, workspace_id, connection_id, repair_id, credentials_generation,
                lifecycle_generation, connection_version)
            VALUES ('00000000-0000-4000-8000-000000971902', 971903, 971904, '00000000-0000-4000-8000-000000971901', 2, 3, 4);
            INSERT INTO github_installation_request (installation_id, account_id, account_login, account_kind, status, received_at)
            VALUES (971901, 4711, 'octo', 'ORGANIZATION', 'PENDING', '2026-12-01Z');
            INSERT INTO connection_hook_registration (id, workspace_id, connection_id, target)
            VALUES ('00000000-0000-4000-8000-000000971903', 971903, 971905, 'GROUP');
            INSERT INTO connection_hook (id, registration_id, workspace_id, target, native_id)
            VALUES ('00000000-0000-4000-8000-000000971904', '00000000-0000-4000-8000-000000971903', 971903, 'GROUP', '55');
            INSERT INTO event_publication (id, listener_id, event_type, serialized_event, publication_date, status)
            VALUES ('00000000-0000-4000-8000-000000971905', 'l1', 'connections.repair.ProviderResourceCleanupRequested',
                    '{"repairId":"00000000-0000-4000-8000-000000971901"}', '2026-12-01Z', 'PUBLISHED'),
                   ('00000000-0000-4000-8000-000000971906', 'l1', 'connections.resource.ProviderResourceCleanupRequested',
                    '{"repairId":"00000000-0000-4000-8000-000000971901"}', '2026-12-01Z', 'PUBLISHED'),
                   ('00000000-0000-4000-8000-000000971907', 'l2', 'work.Other', '{"repairId":"1"}', '2026-12-01Z', 'PUBLISHED');
            INSERT INTO provider_event (workspace_id, provider, subject, scope_key, delivery_key, headers, payload, state, attempt,
                failures, lease_epoch, received_at, available_at)
            VALUES (971901, 'github', 'github.octo.repo.push', '971901', 'github-1',
                '{"X-GitHub-Event":["push"],"Hephaestus-GitHub-Installation-Id":["7"]}', convert_to('{}', 'UTF8'), 'QUEUED', 0, 0, 0,
                '2026-12-01Z', '2026-12-01Z');
            INSERT INTO auth_event (event_type, result, occurred_at)
            VALUES ('INSTALLATION_EVENT_REPLAYED', 'SUCCESS', '2026-12-05 09:19:01+00');
            """;

    /** The facts of these rows in one form, read under the names that the database has at the time. */
    private static final String FACTS = """
            SELECT concat_ws(' | ', 'connection', c.id, c.workspace_id, c.%s, c.state, c.display_name, c.%s, c.%s, c.%s, c.%s, c.%s, c.version)
              FROM connection AS c WHERE c.id BETWEEN 971901 AND 971910 AND c.id <> 971909
            UNION ALL SELECT concat_ws(' | ', 'history', correlation_id, COALESCE(from_state, '-'), to_state, actor_ref, occurred_at)
              FROM connection_audit WHERE connection_id = 971904
            UNION ALL SELECT concat_ws(' | ', 'operation', o::text) FROM %s AS o WHERE o.id::text LIKE '%%971901'
            UNION ALL SELECT concat_ws(' | ', 'owner', workspace_id, connection_id, %s, credentials_generation, lifecycle_generation,
                                       connection_version) FROM %s WHERE workspace_id = 971903
            UNION ALL SELECT concat_ws(' | ', 'installation', i::text) FROM %s AS i WHERE i.installation_id = 971901
            UNION ALL SELECT concat_ws(' | ', 'registration', r::text) FROM %s AS r WHERE r.workspace_id = 971903
            UNION ALL SELECT concat_ws(' | ', 'webhook', h::text) FROM %s AS h WHERE h.workspace_id = 971903
            UNION ALL SELECT concat_ws(' | ', 'publication', id, event_type, serialized_event::jsonb) FROM event_publication
              WHERE id::text LIKE '00000000-0000-4000-8000-0000009719%%'
            UNION ALL SELECT concat_ws(' | ', 'event', subject, delivery_key, headers, state) FROM provider_event WHERE workspace_id = 971901
            UNION ALL SELECT concat_ws(' | ', 'log', event_type) FROM auth_event WHERE occurred_at = '2026-12-05 09:19:01+00'
            ORDER BY 1
            """;

    private static final String OLD_FACTS = FACTS.formatted(
            "instance_key",
            "attention_revision",
            "binding_generation",
            "provider_teardown_requested_at",
            "provider_repair_capture_generation",
            "credentials_rotation_failed_at",
            "provider_resource_repair",
            "repair_id",
            "connection_provider_repair",
            "github_installation_request",
            "connection_hook_registration",
            "connection_hook");

    private static final String NEW_FACTS = FACTS.formatted(
            "credentials_associated_data",
            "problems_revision",
            "authorization_generation",
            "provider_resource_cleanup_requested_at",
            "provider_resource_cleanup_recorded_for_generation",
            "credentials_reencryption_failed_at",
            "provider_resource_operation",
            "operation_id",
            "provider_resource_operation_owner",
            "github_installation",
            "connection_webhook_registration",
            "connection_webhook");

    /** The key that the credentials below are encrypted with. It protects nothing else. */
    private static final String FIXTURE_KEY = "connection-names-fixture-key-001";

    /** The schema of the previous release, with one workspace for each connection that a test writes. */
    private static final TestDatabase BEFORE = before();

    private static TestDatabase before() {
        var database = PostgreSQLTestContainer.createDatabase("connection_names_before");
        PostgreSQLTestContainer.applyDatabaseRoles("connection_names_before");
        var owner = PostgreSQLTestContainer.asOwner(database);
        try {
            PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        } catch (Exception exception) {
            throw new IllegalStateException("The previous schema could not be installed", exception);
        }
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                SELECT id, 'names-' || id, 'Names', 'names-' || id, 'ORG', 'ACTIVE'
                FROM generate_series(971901, 971909) AS id
                """);
        return database;
    }

    /** The 1.0 baseline (v1.0.0-rc.1) is the oldest schema that an upgrade can start from. */
    private static TestDatabase baseline() throws Exception {
        String name = name();
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        change(owner, liquibase -> liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression()));
        return owner;
    }

    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldKeepEachFactOfTheSeedUnderItsNewName(String release) throws Exception {
        var owner = release.equals("baseline") ? baseline() : copy();
        if (release.equals("after")) {
            PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        PracticeMigrationFixture.execute(owner, seed("connection-names.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("connection-names.expect.sql"));
    }

    @Test
    void shouldKeepEachRowAndRuleWhenUpgradedRolledBackAndUpgradedAgain() throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(owner, ROWS);
        var schema = PracticeMigrationFixture.column(owner, SCHEMA);
        var facts = PracticeMigrationFixture.column(owner, OLD_FACTS);
        assertThat(facts).hasSizeGreaterThanOrEqualTo(22);
        var renamed = facts.stream()
                .map(Objects::requireNonNull)
                .map(fact -> fact.replace("UNINSTALLED", "DISCONNECTED")
                        .replace("scm-connection-provisioner", "connection-provisioner"))
                .map(fact -> fact.contains(".ProviderResource") ? fact.replace("repairId", "operationId") : fact)
                // The login of the first connection stood only in its settings.
                .map(fact -> fact.replace("| 7 | ACTIVE | 3 ", "| 7 | ACTIVE | octo | 3 "))
                .toList();

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, NEW_FACTS)).containsExactlyInAnyOrderElementsOf(renamed);
        assertThat(PracticeMigrationFixture.column(owner, OLD_NAMES)).isEmpty();
        assertThat(accounts(owner))
                .containsExactly(
                        "971901 7",
                        "971902 8",
                        "971906 T1",
                        "971907 T2",
                        "971908 1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed",
                        "971910 " + "k".repeat(128));

        rollback(owner);

        assertThat(PracticeMigrationFixture.column(owner, SCHEMA)).isEqualTo(schema);
        assertThat(PracticeMigrationFixture.column(owner, OLD_FACTS))
                .containsExactlyInAnyOrderElementsOf(facts.stream()
                        .map(Objects::requireNonNull)
                        .map(fact -> fact.replace("| 7 | ACTIVE | 3 ", "| 7 | ACTIVE | octo | 3 "))
                        .toList());

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, NEW_FACTS)).containsExactlyInAnyOrderElementsOf(renamed);
    }

    /**
     * Credentials that the last release before the rename encrypted, as they stand in its database. Encrypted by this
     * test, they would open also when the upgrade changed an input of the encryption.
     */
    private static final String STORED_CREDENTIALS = """
            INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
            SELECT id, 'names-' || id, 'Names', 'names-' || id, 'ORG', 'ACTIVE' FROM generate_series(9701, 9707) AS id;
            INSERT INTO connection (id, workspace_id, kind, instance_key, state, server_url, origin, github_installation_id,
                                    gitlab_group_id, slack_team_id, config, credentials_key_version, credentials_encrypted)
            VALUES (9701, 9701, 'GITHUB', '4711', 'ACTIVE', 'https://github.com', 'https://github.com', 4711, NULL, NULL, '{"mode":"GITHUB_APP"}', 1,
                    decode('0206674b9251811e555abc51f79123d378702b136876dffdb2109d8b8acd56b8f4b6519489c589e657abf84a811f3d7f2676'
                         || 'ac118a85a8b59b8c00015af837a3208395893be8945fd78ef67edf2c1afc597aef2f52bc09f186b6ce7277a9837ac2f22ba0'
                         || '0c', 'hex')),
                   (9702, 9702, 'GITHUB', 'pat', 'ACTIVE', 'https://github.com', 'https://github.com', NULL, NULL, NULL, '{"mode":"GITHUB_PAT"}', 1,
                    decode('02c32aaa5201d4a4e41c3b006c6b6fc2e7caca337bfe6a84af64c2f2008ff4af9f18a7fcb2f46c867716a8a904e76bbce4bb'
                         || 'bc25842bd27213269aca837aa27d6f48a36e69da7501fd1eb97ca40a3cf0c0b3e502ee914e89d1f42e51f71c', 'hex')),
                   (9703, 9703, 'GITLAB', 'https://gitlab.com:41', 'ACTIVE', 'https://gitlab.com', 'https://gitlab.com', NULL, 41, NULL, '{"mode":"GITLAB"}', 1,
                    decode('025a74c1e9dd046edfa9f6529670c3bb4a33e65a8fbf06e6424c2cf39e1cf7b770dad320e86f07f510a26a7f2e46e4ab6fc7'
                         || '334fc090bb333e57418907469fddc23847b06f50c9848dee6a07970cf1dc81c01fa7be25d76fea8a58eb458be61df2c3', 'hex')),
                   (9704, 9704, 'GITLAB', 'https://gitlab.com', 'ACTIVE', 'https://gitlab.com', 'https://gitlab.com', NULL, 41, NULL, '{"mode":"GITLAB"}', 1,
                    decode('0284843e3f8943a78edfb0b213a9156b8ae507117ad2fdf1635d3725bc25b3ea35739f1cc9b87180dd5268b86163ec049e69'
                         || '5a69c2ca4505ac75c733bb6ad547d6c5f615ea8289628852219cc8568185df7693789f86def3ee4d9d7f24805f9687669319'
                         || 'da3b17a9d3c370c67fa76ede', 'hex')),
                   (9705, 9705, 'SLACK', 'T0FIXTURE', 'ACTIVE', NULL, 'https://slack.com', NULL, NULL, 'T0FIXTURE', '{"mode":"SLACK"}', 1,
                    decode('025bcf4f9944f7bb4f66642ac935a693473eefb27fb2daccd7f5c83ecf6e48de968b402467e84c036471ae47de75bc654b6d'
                         || '12dfe206336552fbd6adec75e43eb4ad3f66c145e8164f2d6ad2068a648b2caa85956296f98af69d532216', 'hex')),
                   (9706, 9706, 'OUTLINE', '1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed', 'ACTIVE', 'https://docs.example', 'https://docs.example', NULL, NULL, NULL, '{"mode":"OUTLINE"}', 1,
                    decode('0274e7245a225e28c448272d8dcf3bd7204160e182bea714588dd8c787fc4e9168e6f51912f9511666ff0381ef375fe46929'
                         || '16ac2812f537918ddb829b594f170f4598f93ee08b371861e9fca0c9eb5f2dc55009b3577a0a014d469271', 'hex')),
                   (9707, 9707, 'OUTLINE', NULL, 'UNINSTALLED', 'https://docs.example', 'https://docs.example', NULL, NULL, NULL, '{"mode":"OUTLINE"}', 1,
                    decode('02f381b0613ef1beec4349038f3d9250bddc178d7fdda63302833302eecd9c4fb5ec41d77c4cd09f8dfccfa73b4f37c61fc3'
                         || 'b4db9a148d5194e1b3d84374e23a5774be0001455ad2e9dd0c3cc2d22171bd0c670274a5e85729c98de1af23bafb4aed', 'hex'))
            """;

    @Test
    void shouldDecryptEachCredentialThatWasStoredBeforeTheRename() throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(owner, STORED_CREDENTIALS);

        upgrade(owner);

        assertThat(credentials(owner))
                .satisfiesExactly(
                        app -> assertThat(app).contains("INSTALLATION_APP", "4711", "Iv1.fixture"),
                        token -> assertThat(token).contains("BEARER", "fixture-github-token"),
                        oldForm -> assertThat(oldForm).contains("BEARER", "fixture-old-gitlab-token"),
                        newForm -> assertThat(newForm).contains("BEARER", "fixture-gitlab-token", "expiresAt"),
                        slack -> assertThat(slack).contains("BEARER", "fixture-slack-token"),
                        outline -> assertThat(outline).contains("BEARER", "fixture-outline-key"),
                        withoutTeam -> assertThat(withoutTeam).contains("BEARER", "fixture-key-without-team"));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            two installations in one connection  | (971901, 971901, 'GITHUB', '7', 'ACTIVE', 'https://github.com', 'https://github.com', 8, NULL, '{"mode":"GITHUB_APP"}')
            an installation that is no number    | (971901, 971901, 'GITHUB', 'octo', 'UNINSTALLED', 'https://github.com', 'https://github.com', NULL, NULL, '{"mode":"GITHUB_APP"}')
            an installation with 19 digits      | (971901, 971901, 'GITHUB', '9000000000000000001', 'ACTIVE', 'https://github.com', 'https://github.com', 9000000000000000001, NULL, '{"mode":"GITHUB_APP"}')
            two Slack teams in one connection    | (971901, 971901, 'SLACK', 'T1', 'UNINSTALLED', NULL, 'https://slack.com', NULL, 'T2', '{"mode":"SLACK"}')
            an active Outline without its team   | (971901, 971901, 'OUTLINE', NULL, 'ACTIVE', 'https://docs.example', 'https://docs.example', NULL, NULL, '{"mode":"OUTLINE"}')
            two connections of one installation  | (971901, 971901, 'GITHUB', '7', 'UNINSTALLED', 'https://github.com', 'https://github.com', NULL, NULL, '{"mode":"GITHUB_APP"}'), (971902, 971901, 'GITHUB', NULL, 'UNINSTALLED', 'https://github.com', 'https://github.com', 7, NULL, '{"mode":"GITHUB_APP"}')
            """)
    void shouldStopBeforeTheFirstChangeWhenTheNamesCannotHoldAConnection(String reason, String rows) throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(
                owner,
                "INSERT INTO connection (id, workspace_id, kind, instance_key, state, server_url, origin,"
                        + " github_installation_id, slack_team_id, config) VALUES " + rows);
        String applied = "SELECT count(*) FROM databasechangelog";
        var before = PracticeMigrationFixture.column(owner, applied);

        assertThatThrownBy(() -> upgrade(owner))
                .hasStackTraceContaining("The upgrade stopped before it changed the database");

        assertThat(PracticeMigrationFixture.column(owner, applied)).isEqualTo(before);
        assertThat(PracticeMigrationFixture.column(owner, "SELECT to_regclass('public.provider_resource_operation')"))
                .containsOnlyNulls();
    }

    @Test
    void shouldContinueAnOpenRequestOfAPersonAndKeepTheirFinishedExport() throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO account (id, display_name) VALUES (971901, 'Person');
                INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id)
                VALUES ('00000000-0000-4000-8000-000000971910', now(), now(), 971901, 971901);
                INSERT INTO person_data_request (id, state, created_at, expires_at, version, counts_json, completed_json,
                                                 selections_json)
                VALUES ('00000000-0000-4000-8000-000000971911', 'ERASING', now(), now() + interval '1 day', 0,
                    '{"github_installation_request":1,"github_installation_request_adopted":0,"identity":1}',
                    '{"github_installation_request_decider":0}',
                    '{"github_installation_request":{"rows":["github_installation_request"]},
                      "conversation_entry_tool_result_copy":{"rows":[{"columns":{"workspace_id":971901}}]}}'),
                       ('00000000-0000-4000-8000-000000971912', 'PREVIEW', now(), now() + interval '1 day', 0, '{}', '{}', NULL);
                """);
        // An erasure expires the ready exports of its people when it commits, so this export is ready after it.
        PracticeMigrationFixture.execute(owner, """
                WITH fence AS MATERIALIZED (
                    SELECT pg_advisory_xact_lock(hashtext('account-export-sources'), hashtext('971901') & 63) AS taken)
                INSERT INTO account_export (account_id, status, expires_at, payload)
                SELECT 971901, 'READY', now() + interval '1 day', convert_to('{}', 'UTF8') FROM fence;
                """);

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT concat_ws(' ', counts_json::jsonb, completed_json::jsonb, selections_json::jsonb) FROM person_data_request
                WHERE id::text LIKE '00000000-0000-4000-8000-0000009719%' ORDER BY id
                """)).containsExactly("""
                        {"identity": 1, "github_installation": 1, "github_installation_adopted": 0} \
                        {"github_installation_decider": 0} \
                        {"github_installation": {"rows": ["github_installation_request"]}, \
                        "conversation_entry_tool_result_copy": {"rows": [{"columns": {"workspace_id": 971901}}]}}""", "{} {}");
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT status FROM account_export WHERE account_id = 971901"))
                .containsExactly("READY");
    }

    @Test
    void shouldKeepTheRulesOfAConnectionOnTheColumnsOfItsProvider() throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(owner, ROWS);
        upgrade(owner);

        String app =
                "(971902, 'GITHUB', 'DISCONNECTED', 'https://github.com', 'https://github.com', %s, NULL, '{\"mode\":\"%s\"}')";
        String team = "(971904, '%s', 'DISCONNECTED', NULL, %s, NULL, %s, '{\"mode\":\"%s\"}')";
        assertRefused(owner, app.formatted("NULL", "GITHUB_PAT"), "uq_connection_one_github_token_per_workspace");
        assertRefused(
                owner,
                app.formatted("7", "GITHUB_APP")
                        .replace("DISCONNECTED", "ACTIVE")
                        .replace("971902", "971906"),
                "uq_connection_one_github_installation");
        assertRefused(
                owner,
                app.formatted("8", "GITHUB_APP").replace("971902", "971901"),
                "uq_connection_workspace_github_installation");
        assertRefused(
                owner,
                team.formatted("SLACK", "'https://slack.com'", "'T1'", "SLACK"),
                "uq_connection_workspace_provider_team");
        assertRefused(
                owner,
                team.formatted("OUTLINE", "NULL", "'1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed'", "OUTLINE"),
                "uq_connection_workspace_provider_team");
        assertRefused(
                owner, app.formatted("9", "GITHUB_APP").replace("DISCONNECTED", "UNINSTALLED"), "ck_connection_state");
        assertRefused(
                owner, app.formatted("9", "GITHUB_APP").replace(", NULL,", ", 'T9',"), "ck_connection_provider_ids");
        assertRefused(
                owner,
                "(971904, 'OUTLINE', 'ACTIVE', 'https://docs.example', 'https://docs.example', NULL, NULL,"
                        + " '{\"mode\":\"OUTLINE\"}')",
                "ck_connection_provider_ids");
        // A tool that the rule does not name can connect a team.
        insert(owner, team.formatted("FIGMA", "NULL", "'team-6'", "FIGMA"));
        // An installation can come back to another workspace after its connection ended.
        insert(owner, app.formatted("8", "GITHUB_APP"));

        // Each start of a server runs the check before this upgrade again. The names are new, so it reads no row: this
        // installation would stop the upgrade, and it stops no later start.
        insert(owner, app.formatted("9000000000000000001", "GITHUB_APP").replace("971902", "971907"));
        change(owner, liquibase -> liquibase.update(1, new Contexts("prod"), new LabelExpression()));

        var application = PostgreSQLTestContainer.asApplication(owner);
        PracticeMigrationFixture.execute(
                application, "UPDATE github_installation SET status = 'DECLINED' WHERE installation_id = 971901");
        assertThat(PracticeMigrationFixture.column(
                        application, "SELECT connection_id FROM public.connection_webhook_holders('GROUP', '55')"))
                .containsExactly("971905");
        assertThat(PracticeMigrationFixture.column(application, "SELECT id FROM connection_webhook"))
                .isEmpty();
        PracticeMigrationFixture.execute(
                owner, "DELETE FROM provider_resource_operation WHERE id = '00000000-0000-4000-8000-000000971901'");
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT operation_id FROM provider_resource_operation_owner WHERE workspace_id = 971903"))
                .isEmpty();
    }

    @Test
    void shouldRefuseTheRollbackWhenThePreviousReleaseCannotReadANewCredential() throws Exception {
        var owner = copy();
        upgrade(owner);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, origin, provider_team_id, config,
                                        credentials_key_version, credentials_encrypted)
                VALUES (971901, 971901, 'SLACK', gen_random_uuid()::text, 'ACTIVE', 'https://slack.com', 'T1', '{"mode":"SLACK"}',
                        1, decode('02', 'hex'))
                """);

        assertThatThrownBy(() -> rollback(owner))
                .hasStackTraceContaining("the previous release cannot read its credential");

        assertThat(PracticeMigrationFixture.column(owner, "SELECT provider_team_id FROM connection WHERE id = 971901"))
                .containsExactly("T1");
    }

    /** The key of the previous release names the account. A row of this release has a random text there. */
    @Test
    void shouldGiveAConnectionOfThisReleaseItsKeyInARollback() throws Exception {
        var owner = copy();
        upgrade(owner);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, server_url, origin,
                                        gitlab_group_id, provider_team_id, config)
                VALUES (971901, 971901, 'GITLAB', gen_random_uuid()::text, 'DISCONNECTED', 'https://gitlab.com', 'https://gitlab.com',
                        41, NULL, '{"mode":"GITLAB"}'),
                       (971902, 971901, 'GITLAB', gen_random_uuid()::text, 'DISCONNECTED', 'https://gitlab.com', 'https://gitlab.com',
                        42, NULL, '{"mode":"GITLAB"}'),
                       (971903, 971901, 'FIGMA', gen_random_uuid()::text, 'ACTIVE', NULL, NULL, NULL, 'team-6', '{"mode":"FIGMA"}'),
                       (971904, 971901, 'FIGMA', gen_random_uuid()::text, 'DISCONNECTED', NULL, NULL, NULL, 'team-7', '{"mode":"FIGMA"}'),
                       (971905, 971901, 'GITLAB', gen_random_uuid()::text, 'DISCONNECTED', 'https://' || repeat('g', 130) || '.test',
                        'https://' || repeat('g', 130) || '.test', 43, NULL, '{"mode":"GITLAB"}')
                """);
        var random = PracticeMigrationFixture.column(
                owner, "SELECT credentials_associated_data FROM connection WHERE id = 971905");

        rollback(owner);

        assertThat(PracticeMigrationFixture.column(owner, "SELECT instance_key FROM connection ORDER BY id"))
                .as("an address that is too long for the key leaves the random text")
                .containsExactly(
                        "https://gitlab.com:41", "https://gitlab.com:42", "team-6", "team-7", random.getFirst());

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT COALESCE(gitlab_group_id::text, provider_team_id) FROM connection ORDER BY id"))
                .containsExactly("41", "42", "team-6", "team-7", "43");
    }

    private static void insert(TestDatabase database, String row) {
        PracticeMigrationFixture.execute(
                database,
                "INSERT INTO connection (workspace_id, kind, state, server_url, origin, github_installation_id,"
                        + " provider_team_id, config, credentials_associated_data) VALUES "
                        + row.substring(0, row.length() - 1) + ", gen_random_uuid()::text)");
    }

    private static void assertRefused(TestDatabase database, String row, String constraint) {
        assertThatThrownBy(() -> insert(database, row)).hasStackTraceContaining(constraint);
    }

    /** Each credential as the server of this release reads it. */
    private static List<String> credentials(TestDatabase database) throws Exception {
        var converter = new CredentialBundleConverter(FIXTURE_KEY);
        var credentials = new ArrayList<String>();
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var rows = connection.createStatement().executeQuery("""
                        SELECT workspace_id, kind, credentials_associated_data, credentials_encrypted, credentials_key_version
                        FROM connection WHERE id BETWEEN 9701 AND 9707 ORDER BY id
                        """)) {
            while (rows.next()) {
                var context = new EncryptionContext(
                        rows.getLong(1),
                        IntegrationKind.valueOf(rows.getString(2)),
                        rows.getString(3),
                        "connection.credentials_encrypted");
                credentials.add(new JsonMapper()
                        .writeValueAsString(converter.decrypt(rows.getBytes(4), context, rows.getInt(5))));
            }
        }
        return credentials;
    }

    private static List<@Nullable String> accounts(TestDatabase database) {
        return PracticeMigrationFixture.column(database, """
                SELECT id || ' ' || COALESCE(github_installation_id::text, provider_team_id) FROM connection
                WHERE id BETWEEN 971901 AND 971910
                    AND num_nonnulls(github_installation_id, provider_team_id) = 1 ORDER BY id
                """);
    }

    private static String name() {
        return "connection_names_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static TestDatabase copy() {
        return PostgreSQLTestContainer.asOwner(TestDatabaseCleanup.copyDatabase(name(), BEFORE));
    }

    private static void upgrade(TestDatabase database) throws Exception {
        change(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
    }

    private static void rollback(TestDatabase database) throws Exception {
        change(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));
    }

    private static void change(TestDatabase database, Change change) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            change.run(liquibase);
        }
    }

    private static String seed(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                ConnectionNamesMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private interface Change {
        void run(Liquibase liquibase) throws Exception;
    }
}
