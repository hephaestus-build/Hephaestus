package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Every state change that the server makes on a stored row is legal for the database: no check, trigger or key that a
 * migration adds refuses it. A pull request that adds stored states registers each of its transitions here, and each one must change the row it
 * arranged into the declared target state.
 */
@Tag("database")
class StoredTransitionQualificationTest {

    private static final String MONITORED_REPOSITORY = """
            INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES(997112,'w997112','W997112','w997112','ORG','ACTIVE');
            INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,server_url,origin,github_installation_id,config)
                VALUES(997112,997112,'GITHUB','997112','ACTIVE','https://github.com','https://github.com',997112,
                    '{"mode":"GITHUB_APP","enabledStreams":[]}');
            INSERT INTO repository_to_monitor(id,workspace_id,generated_paths,name_with_owner,native_id)
                VALUES(997112,997112,'[]','repo/w997112',997112);
            """;

    /**
     * The registered transitions. Each one arranges a row in its source state, moves it to its target state, and
     * proves that the row reached it.
     */
    static final List<StoredTransition> TRANSITIONS = List.of(
            new StoredTransition(
                    "workspace authority_generation 0 -> 1 when a membership ends (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997101,'w997101','W997101','w997101','ORG','ACTIVE');
                    INSERT INTO account(id,display_name) VALUES(997101,'Leaving member');
                    INSERT INTO membership(workspace_id,account_id,role) VALUES(997101,997101,'MEMBER')""",
                    "DELETE FROM membership WHERE workspace_id = 997101 AND account_id = 997101",
                    "SELECT authority_generation = 1 FROM workspace WHERE id = 997101"),
            new StoredTransition(
                    "workspace ACTIVE -> SUSPENDED raises authority_generation 0 -> 1 (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997104,'w997104','W997104','w997104','ORG','ACTIVE')""",
                    "UPDATE workspace SET status = 'SUSPENDED' WHERE id = 997104",
                    "SELECT status = 'SUSPENDED' AND authority_generation = 1 FROM workspace WHERE id = 997104"),
            new StoredTransition(
                    "workspace closed_generation 0 -> 1 when it leaves active, and a resume keeps it (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997113,'w997113','W997113','w997113','ORG','ACTIVE');
                    UPDATE workspace SET status = 'SUSPENDED' WHERE id = 997113""",
                    "UPDATE workspace SET status = 'ACTIVE' WHERE id = 997113",
                    "SELECT status = 'ACTIVE' AND closed_generation = 1 AND authority_generation = 1"
                            + " FROM workspace WHERE id = 997113"),
            new StoredTransition(
                    "membership narrowed_generation 0 -> 1 when it ends, and the others keep theirs (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997114,'w997114','W997114','w997114','ORG','ACTIVE');
                    INSERT INTO account(id,display_name) VALUES(997114,'Leaving member'),(997115,'Colleague');
                    INSERT INTO membership(workspace_id,account_id,role)
                        VALUES(997114,997114,'MEMBER'),(997114,997115,'MEMBER')""",
                    "UPDATE membership SET left_at = now() WHERE workspace_id = 997114 AND account_id = 997114",
                    "SELECT array_agg(narrowed_generation ORDER BY account_id) = ARRAY[1, 0]::bigint[]"
                            + " FROM membership WHERE workspace_id = 997114"),
            new StoredTransition(
                    "membership added again after a deletion starts at narrowed_generation 1 (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997116,'w997116','W997116','w997116','ORG','ACTIVE');
                    INSERT INTO account(id,display_name) VALUES(997116,'Returning member');
                    INSERT INTO membership(workspace_id,account_id,role) VALUES(997116,997116,'MEMBER');
                    DELETE FROM membership WHERE workspace_id = 997116""",
                    "INSERT INTO membership(workspace_id,account_id,role) VALUES(997116,997116,'MEMBER')",
                    "SELECT narrowed_generation = 1 FROM membership WHERE workspace_id = 997116"),
            new StoredTransition(
                    "account ACTIVE -> BLOCKED raises authority_generation 0 -> 1 (ADR 0134)",
                    "INSERT INTO account(id,display_name,status) VALUES(997105,'Blocked person','ACTIVE')",
                    "UPDATE account SET status = 'BLOCKED' WHERE id = 997105",
                    "SELECT status = 'BLOCKED' AND authority_generation = 1 FROM account WHERE id = 997105"),
            new StoredTransition(
                    "connection authorization_generation 1 -> 2 when it is reconnected (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997106,'w997106','W997106','w997106','ORG','ACTIVE');
                    INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,origin,provider_team_id,config)
                        VALUES(997106,997106,'SLACK','T997106','ACTIVE','https://slack.com','T997106','{"mode":"SLACK"}')""",
                    "UPDATE connection SET lifecycle_generation = lifecycle_generation + 1 WHERE id = 997106",
                    "SELECT authorization_generation = 2 FROM connection WHERE id = 997106"),
            new StoredTransition(
                    "account authority_generation 0 -> 1 when an identity is unlinked (ADR 0134)",
                    """
                    INSERT INTO account(id,display_name,status) VALUES(997107,'Unlinked person','ACTIVE');
                    INSERT INTO identity_provider(id,type,server_url) VALUES(997107,'SLACK','https://slack-997107.test');
                    INSERT INTO identity(id,account_id,provider_id,provider_user_key,provider_team_id,linked_via)
                        VALUES(997107,997107,997107,'U997107','T997107','MANUAL')""",
                    "UPDATE identity SET disabled_at = now() WHERE id = 997107",
                    "SELECT authority_generation = 1 FROM account WHERE id = 997107"),
            new StoredTransition(
                    "account authority_generation 0 -> 1 when its membership ends (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997108,'w997108','W997108','w997108','ORG','ACTIVE');
                    INSERT INTO account(id,display_name,status) VALUES(997108,'Leaving person','ACTIVE');
                    INSERT INTO membership(workspace_id,account_id,role) VALUES(997108,997108,'MEMBER')""",
                    "UPDATE membership SET left_at = now() WHERE workspace_id = 997108 AND account_id = 997108",
                    "SELECT authority_generation = 1 FROM account WHERE id = 997108"),
            new StoredTransition(
                    "connection authorization_generation 1 -> 2 when its workspace is suspended (ADR 0134)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997109,'w997109','W997109','w997109','ORG','ACTIVE');
                    INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,origin,provider_team_id,config)
                        VALUES(997109,997109,'SLACK','T997109','ACTIVE','https://slack.com','T997109','{"mode":"SLACK"}')""",
                    "UPDATE workspace SET status = 'SUSPENDED' WHERE id = 997109",
                    "SELECT authorization_generation = 2 FROM connection WHERE id = 997109"),
            new StoredTransition("agent_run LEASED -> ENDED AUTHORITY_CHANGED (ADR 0134)", """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997102,'w997102','W997102','w997102','ORG','ACTIVE');
                    INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,lease_epoch,
                        leased_until,available_at,created_at,started_at)
                        VALUES('00000000-0000-4000-8000-000000997102',997102,'TURN','INTERACTIVE',
                            'conversation:997102','LEASED',0,1,now() + interval '1 minute',now(),now(),now())""", """
                    UPDATE agent_run SET state = 'ENDED', leased_until = NULL, stop_reason = 'AUTHORITY_CHANGED',
                        ended_at = clock_timestamp()
                    WHERE id = '00000000-0000-4000-8000-000000997102' AND lease_epoch = 1 AND state = 'LEASED'""", """
                    SELECT state = 'ENDED' AND stop_reason = 'AUTHORITY_CHANGED'
                    FROM agent_run WHERE id = '00000000-0000-4000-8000-000000997102'"""),
            new StoredTransition("review -> CANCELLED AUTHORITY_CHANGED (ADR 0134)", """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997103,'w997103','W997103','w997103','ORG','ACTIVE');
                    INSERT INTO item(id,workspace_id,kind,source_id) VALUES(997103,997103,'test.item',997103);
                    INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,ordered_at,version_kind,audience)
                        VALUES('00000000-0000-4000-8000-000000997103',997103,997103,'ITEM','test:1','REQUEST',now(),
                        'ITEM_REVISION','PERSONAL')""", """
                    UPDATE review SET status = 'CANCELLED', stop_reason = 'AUTHORITY_CHANGED', completed_at = now()
                    WHERE id = '00000000-0000-4000-8000-000000997103'""", """
                    SELECT status = 'CANCELLED' AND stop_reason = 'AUTHORITY_CHANGED'
                    FROM review WHERE id = '00000000-0000-4000-8000-000000997103'"""),
            new StoredTransition(
                    "repository_to_monitor UNPROVEN PENDING -> RESTRICTED PROVEN READERS_LISTED (#4906)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997110,'w997110','W997110','w997110','ORG','ACTIVE');
                    INSERT INTO repository_to_monitor(id,workspace_id,generated_paths,name_with_owner,native_id)
                        VALUES(997110,997110,'[]','course/w997110',997110)""",
                    """
                    UPDATE repository_to_monitor
                    SET proof_generation = proof_generation + 1, readers_synced_at = statement_timestamp(),
                        visibility_class = 'RESTRICTED', proof_state = 'PROVEN', proof_reason = 'READERS_LISTED'
                    WHERE id = 997110 AND workspace_id = 997110""",
                    """
                    SELECT visibility_class = 'RESTRICTED' AND proof_state = 'PROVEN' AND proof_reason = 'READERS_LISTED'
                    FROM repository_to_monitor WHERE id = 997110"""),
            new StoredTransition(
                    "repository_to_monitor RESTRICTED PROVEN -> UNPROVEN FAILED READERS_NOT_LISTABLE drops its readers (#4906)",
                    """
                    INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                        VALUES(997111,'w997111','W997111','w997111','ORG','ACTIVE');
                    INSERT INTO identity_provider(id,type,server_url) VALUES(997111,'GITHUB','https://github-997111.test');
                    INSERT INTO repository_to_monitor(id,workspace_id,generated_paths,name_with_owner,native_id,
                            visibility_class,proof_state,proof_reason,readers_synced_at)
                        VALUES(997111,997111,'[]','course/w997111',997111,'RESTRICTED','PROVEN','READERS_LISTED',now());
                    INSERT INTO resource_reader(workspace_id,repository_to_monitor_id,provider_id,reader_native_id)
                        VALUES(997111,997111,997111,1)""",
                    """
                    UPDATE repository_to_monitor
                    SET proof_generation = proof_generation + 1,
                        visibility_class = 'UNPROVEN', proof_state = 'FAILED', proof_reason = 'READERS_NOT_LISTABLE'
                    WHERE id = 997111 AND workspace_id = 997111""",
                    """
                    SELECT visibility_class = 'UNPROVEN' AND proof_state = 'FAILED'
                        AND proof_reason = 'READERS_NOT_LISTABLE'
                        AND NOT EXISTS (SELECT 1 FROM resource_reader WHERE repository_to_monitor_id = 997111)
                    FROM repository_to_monitor WHERE id = 997111"""),
            new StoredTransition(
                    "repository_to_monitor PENDING -> FAILED CREDENTIAL_REVOKED",
                    MONITORED_REPOSITORY,
                    "UPDATE connection SET problems = '{\"CREDENTIAL_REFUSED\":{\"revision\":1}}' WHERE id = 997112",
                    """
                    SELECT visibility_class = 'UNPROVEN' AND proof_state = 'FAILED' AND proof_reason = 'CREDENTIAL_REVOKED'
                    FROM repository_to_monitor WHERE id = 997112"""),
            new StoredTransition(
                    "repository_to_monitor PENDING -> FAILED PROVIDER_SUSPENDED",
                    MONITORED_REPOSITORY,
                    "UPDATE connection SET problems = '{\"PROVIDER_SUSPENDED\":{\"revision\":1}}' WHERE id = 997112",
                    """
                    SELECT visibility_class = 'UNPROVEN' AND proof_state = 'FAILED' AND proof_reason = 'PROVIDER_SUSPENDED'
                    FROM repository_to_monitor WHERE id = 997112"""),
            new StoredTransition(
                    "repository_to_monitor FAILED -> PENDING after repair",
                    MONITORED_REPOSITORY
                            + "UPDATE connection SET problems = '{\"CREDENTIAL_REFUSED\":{\"revision\":1}}' WHERE id ="
                            + " 997112",
                    "UPDATE connection SET problems = '{}' WHERE id = 997112",
                    """
                    SELECT visibility_class = 'UNPROVEN' AND proof_state = 'PENDING' AND proof_reason = 'AWAITING_READERS'
                    FROM repository_to_monitor WHERE id = 997112"""),
            new StoredTransition(
                    "repository_to_monitor FAILED CREDENTIAL_REVOKED -> FAILED RESOURCE_UNAVAILABLE after repair",
                    MONITORED_REPOSITORY + """
                        UPDATE repository_to_monitor SET unavailable_since = now(),
                            unavailable_retry_at = now() + interval '1 day',
                            proof_state = 'FAILED', proof_reason = 'RESOURCE_UNAVAILABLE' WHERE id = 997112;
                        UPDATE connection SET problems = '{"CREDENTIAL_REFUSED":{"revision":1}}' WHERE id = 997112\
                        """,
                    "UPDATE connection SET problems = '{}' WHERE id = 997112",
                    """
                    SELECT visibility_class = 'UNPROVEN' AND proof_state = 'FAILED' AND proof_reason = 'RESOURCE_UNAVAILABLE'
                        AND unavailable_retry_at = now() + interval '1 day'
                    FROM repository_to_monitor WHERE id = 997112"""));

    @Test
    void shouldApplyEveryRegisteredTransitionOnTheMigratedSchema() {
        var database = PostgreSQLTestContainer.createMigratedDatabase("stored_transitions");
        assertThat(refusals(database, TRANSITIONS)).isEmpty();
    }

    @Test
    void shouldReportARegisteredTransitionThatAConstraintRefuses() {
        var database = PostgreSQLTestContainer.createDatabase("stored_transitions_fixture");
        PracticeMigrationFixture.execute(database, """
                CREATE TABLE stored_state (id int PRIMARY KEY, state varchar(10) NOT NULL
                    CONSTRAINT ck_stored_state_state CHECK (state IN ('OPEN', 'CLOSED')))
                """);
        var close = new StoredTransition(
                "stored_state OPEN -> CLOSED",
                "INSERT INTO stored_state VALUES (1, 'OPEN')",
                "UPDATE stored_state SET state = 'CLOSED' WHERE id = 1",
                "SELECT state = 'CLOSED' FROM stored_state WHERE id = 1");
        var archive = new StoredTransition(
                "stored_state CLOSED -> ARCHIVED",
                "INSERT INTO stored_state VALUES (1, 'CLOSED')",
                "UPDATE stored_state SET state = 'ARCHIVED' WHERE id = 1",
                "SELECT state = 'ARCHIVED' FROM stored_state WHERE id = 1");

        assertThat(refusals(database, List.of(close, archive)))
                .singleElement()
                .asString()
                .startsWith("stored_state CLOSED -> ARCHIVED: ")
                .contains("ck_stored_state_state");
    }

    @Test
    void shouldReportARegisteredTransitionThatChangesNoRowOrMissesItsTargetState() {
        var database = PostgreSQLTestContainer.createDatabase("stored_transitions_unchanged");
        PracticeMigrationFixture.execute(database, """
                CREATE TABLE stored_state (id int PRIMARY KEY, state varchar(10) NOT NULL)
                """);
        var otherRow = new StoredTransition(
                "stored_state OPEN -> CLOSED on another row",
                "INSERT INTO stored_state VALUES (1, 'OPEN')",
                "UPDATE stored_state SET state = 'CLOSED' WHERE id = 2",
                "SELECT state = 'CLOSED' FROM stored_state WHERE id = 1");
        var wrongTarget = new StoredTransition(
                "stored_state OPEN -> CLOSED that writes OPEN",
                "INSERT INTO stored_state VALUES (1, 'OPEN')",
                "UPDATE stored_state SET state = 'OPEN' WHERE id = 1",
                "SELECT state = 'CLOSED' FROM stored_state WHERE id = 1");

        assertThat(refusals(database, List.of(otherRow, wrongTarget)))
                .containsExactly(
                        "stored_state OPEN -> CLOSED on another row: changed no row",
                        "stored_state OPEN -> CLOSED that writes OPEN: the arranged row did not reach the target state");
    }

    /**
     * Runs each transition in its own transaction, which it then rolls back. Deferred constraints are checked at once,
     * so a refusal that would come at commit is reported too.
     */
    private static List<String> refusals(TestDatabase database, List<StoredTransition> transitions) {
        var refusals = new ArrayList<String>();
        for (var transition : transitions) {
            try (var connection =
                            DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                    var statement = connection.createStatement()) {
                connection.setAutoCommit(false);
                statement.execute("SET CONSTRAINTS ALL IMMEDIATE");
                statement.execute(transition.arrange());
                try {
                    if (statement.executeUpdate(transition.transition()) == 0)
                        refusals.add(transition.name() + ": changed no row");
                    else if (!reached(statement, transition))
                        refusals.add(transition.name() + ": the arranged row did not reach the target state");
                } catch (SQLException refused) {
                    refusals.add(transition.name() + ": " + refused.getMessage());
                } finally {
                    connection.rollback();
                }
            } catch (SQLException arrangement) {
                throw new IllegalStateException("Cannot arrange " + transition.name(), arrangement);
            }
        }
        return refusals;
    }

    private static boolean reached(Statement statement, StoredTransition transition) throws SQLException {
        try (var result = statement.executeQuery(transition.reached())) {
            return result.next() && result.getBoolean(1) && !result.next();
        }
    }

    /**
     * One state change of a stored row.
     *
     * @param arrange SQL that inserts the row, and any row it needs, in the source state
     * @param transition the update that the server runs to reach the target state
     * @param reached a query of one boolean row: whether the arranged row is in the target state
     */
    record StoredTransition(String name, String arrange, String transition, String reached) {}
}
