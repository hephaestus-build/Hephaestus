package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * A {@code SECURITY DEFINER} function runs with its owner's rights. Owned by {@code hephaestus_owner}, it reaches every
 * table the owner may use, and it passes the row policies of the owner's tables unless a table forces row-level
 * security. The chart's default privileges give {@code hephaestus_app} EXECUTE on every routine that
 * {@code hephaestus_owner} creates in {@code public}, so the server may call a definer function as soon as a migration
 * adds it. This list is the guard: each
 * definer function that the application role can call is named here, owned by the owner, pins its search path and
 * keeps {@code PUBLIC} out.
 */
@Tag("database")
class DefinerFunctionAllowlistDatabaseTest {

    /** Every definer function the application role may call, each a narrow job that crosses a boundary on purpose. */
    private static final Set<String> ALLOWED = Set.of(
            "github.any_workspace_awaits_team_sync(workspaces bigint[], since timestamp with time zone, provider bigint)",
            "public.calibration_owners()",
            "public.calibration_reviews(captures uuid[])",
            "public.person_calibration_captures(person_account bigint, people jsonb, repositories bigint[], roles jsonb)",
            "public.erase_calibration_captures(ws bigint, captures uuid[])",
            "public.erase_calibration_sources(ws bigint, kinds text, items bigint[])",
            "public.captured_version_facts(workspace bigint, works bigint[], versions uuid[], row_lock text)",
            "public.card_command_keys(feedback_ids uuid[])",
            "public.card_command_export(command_keys jsonb)",
            "public.delete_feedback_copy_locations(p_workspace bigint, cutoff timestamp with time zone)",
            "public.erase_person_feedback_copy_locations(identities jsonb, ids bigint[])",
            "public.keep_feedback_copy_locations(p_workspace bigint, copy_ids uuid[], locators text[],"
                    + " recorded timestamp with time zone)",
            "public.person_feedback_copy_locations(identities jsonb)",
            "public.review_people(ws bigint, review_key uuid)",
            "public.item_refresh(items bigint[])",
            "public.item_end(workspace bigint, item bigint, at timestamp with time zone)",
            "public.item_restore(workspace bigint, item bigint)",
            "public.item_connect(workspace bigint, item bigint, connection bigint)",
            "public.item_disconnect(workspace bigint, item bigint, connection bigint, at timestamp with time zone)",
            "public.reassign_review_people(claimed bigint, unclaimed bigint)",
            "public.review_steps_of_jobs(p_jobs uuid[])",
            "public.erase_review_steps(p_workspace bigint, p_jobs uuid[])",
            "public.clear_earlier_result_calls(p_workspace bigint, p_results uuid[])",
            "public.clear_review_steps(p_workspace bigint, p_jobs uuid[], p_kept_copy uuid)",
            "public.close_review_steps(p_workspace bigint, p_job uuid)",
            "public.expire_review_steps(p_cutoff timestamp with time zone, p_limit integer)",
            "public.workspaces_with_expired_copy_locations(cutoff timestamp with time zone)",
            "public.workspace_action_choice(p_workspace bigint, p_tool text, p_action text)",
            "public.record_review_feedback(p_workspace bigint, p_review uuid, p_audience character varying,"
                    + " p_account bigint, p_state character varying, p_reason character varying, may_create boolean)",
            "public.settled_review_occasions(ws bigint, work_id bigint, event_keys uuid[])",
            "public.oldest_review_wake()",
            "public.unfinished_review_occasions(workspace_ids bigint[], lapse interval, enabled boolean)",
            "public.recorded_review_occasions(event_keys uuid[])",
            "public.due_review_occasions(due timestamp with time zone, expired timestamp with time zone, retired timestamp with time zone, enabled boolean, max_rows integer, skip_rows integer)",
            "public.person_review_feedback()",
            "public.person_plan_rows(p_table text)",
            "public.erase_person_plan_rows(p_table text)",
            "public.claim_person_plan_rows(p_unclaimed bigint, p_claimed bigint)",
            "public.workspaces_with_quiet_over(p_now timestamp with time zone)",
            "public.person_review_feedback_calls()",
            "public.erase_person_review_feedback_calls()",
            "public.erase_person_review_feedback()",
            "public.workspaces_with_expired_review_feedback(cutoff timestamp with time zone)",
            "public.practice_workflows(p_workspace bigint, p_ids bigint[])",
            "public.delete_practice_workflows(p_workspace bigint)",
            "public.take_sessions(rule text, subject_id bigint, other_id bigint)",
            "public.workspace_feedback_defaults(p_workspace bigint)",
            "public.workspace_feedback_sending(p_workspace bigint)",
            "public.workspace_review_scope(p_workspace bigint)",
            "public.llm_workspace_budgets(p_workspace bigint, lock_purse text)",
            "github.repository_reader_keys(identities jsonb)",
            "gitlab.project_reader_keys(identities jsonb)",
            "gitlab.erase_project_readers(identities jsonb)",
            "gitlab.connections_of_project(p_provider bigint, p_native bigint)",
            "gitlab.forget_project_readers(p_provider bigint, p_projects bigint[], p_readers bigint[])",
            "gitlab.move_connected_projects(p_provider bigint, p_native bigint, p_from text)",
            "gitlab.narrow_connected_projects(p_provider_id bigint, p_native_id bigint)",
            "gitlab.any_workspace_awaits_group_sync(workspaces bigint[], since timestamp with time zone, provider bigint)",
            "github.erase_repository_readers(identities jsonb)",
            "public.connection_webhook_holders(p_target text, p_native_id text)",
            "public.connection_webhook_recorded()",
            "public.erase_person_mentoring_plans()",
            "public.maintain_auth_event_partitions()",
            "public.mentoring_due_work(work_kind text, max_age_seconds bigint, scope_workspace_id bigint,"
                    + " after_due timestamp with time zone, after_id uuid, skip_workspace_ids bigint[],"
                    + " skip_account_ids bigint[], max_rows integer)",
            "public.mentor_call_source(attempt uuid, epoch bigint)",
            "public.mentor_erase_workspace(workspace bigint)",
            "public.mentor_review_boards(after_workspace bigint, after_board bigint, lim integer)",
            "public.own_mentoring_plans(p_workspace bigint, p_held uuid)",
            "public.person_mentoring_plans()",
            "public.erase_person_practice_publications()",
            "public.erase_person_workflow_decisions()",
            "public.person_practice_publications()",
            "public.person_row_sweep(rule text, subject_id bigint, other_id bigint, cutoff timestamp with time zone)");

    /** A fresh install: the roles first, then the owner migrates the empty database. */
    private static final TestDatabase INSTALLED = install();

    private static TestDatabase install() {
        TestDatabase database = PostgreSQLTestContainer.createDatabase("hephaestus_definer_allowlist");
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_definer_allowlist");
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "dev,prod");
        return database;
    }

    @Test
    void shouldLetTheApplicationRoleCallOnlyListedOwnedPinnedAndClosedDefinerFunctions() throws SQLException {
        assertOnlyListedOwnedPinnedAndClosed(INSTALLED);
    }

    /**
     * Each change breaks one property; the same assertion as the installed database must refuse it, for that property.
     * The unlisted function revokes the EXECUTE that PostgreSQL gives {@code PUBLIC} by default, so only the list
     * catches it.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource(
            delimiter = '|',
            value = {
                "an unlisted function|unlisted|owner|definer functions the application role can call"
                        + "|CREATE FUNCTION public.definer_probe() RETURNS bigint LANGUAGE sql SECURITY DEFINER"
                        + " SET search_path = pg_catalog, pg_temp AS 'SELECT 1';"
                        + " REVOKE EXECUTE ON FUNCTION public.definer_probe() FROM PUBLIC",
                "a wider search path|search_path|owner|pins search_path"
                        + "|ALTER FUNCTION public.maintain_auth_event_partitions()"
                        + " SET search_path = pg_catalog, pg_temp, public",
                "a grant to PUBLIC|public|owner|PUBLIC may call"
                        + "|GRANT EXECUTE ON FUNCTION public.maintain_auth_event_partitions() TO PUBLIC",
                "another owner|owner_role|administrator|owner of"
                        + "|ALTER FUNCTION public.maintain_auth_event_partitions() OWNER TO CURRENT_USER",
            })
    void shouldRefuseADefinerFunctionThatBreaksTheRule(
            String change, String probeName, String role, String refusal, String statement) throws SQLException {
        TestDatabase probe = TestDatabaseCleanup.copyDatabase("hephaestus_definer_" + probeName, INSTALLED);
        try (Connection connection = connect(role.equals("owner") ? PostgreSQLTestContainer.asOwner(probe) : probe)) {
            jdbc(connection).execute(statement);
        }

        assertThatThrownBy(() -> assertOnlyListedOwnedPinnedAndClosed(probe))
                .as(change)
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(refusal);
    }

    /**
     * The definer functions that the application role can call by name: it may execute them and use their schema.
     * Functions that an extension owns, such as pg_partman's, belong to the extension's own contract and are left out.
     * Signatures name the function's schema. PostgreSQL's own schemas hold its built-in routines and are left out.
     */
    private static void assertOnlyListedOwnedPinnedAndClosed(TestDatabase database) throws SQLException {
        try (Connection connection = connect(database)) {
            var functions = jdbc(connection).queryForList("""
                            SELECT format('%I.%I(%s)', n.nspname, p.proname, pg_get_function_identity_arguments(p.oid))
                                       AS signature,
                                   pg_get_userbyid(p.proowner) AS owner,
                                   coalesce('search_path=pg_catalog, pg_temp' = ANY(p.proconfig), false) AS pinned,
                                   EXISTS (SELECT FROM aclexplode(coalesce(p.proacl, acldefault('f', p.proowner))) a
                                           WHERE a.grantee = 0 AND a.privilege_type = 'EXECUTE') AS public_calls
                            FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                            WHERE p.prosecdef AND n.nspname NOT IN ('pg_catalog', 'information_schema')
                              AND has_function_privilege('hephaestus_app', p.oid, 'EXECUTE')
                              AND has_schema_privilege('hephaestus_app', n.oid, 'USAGE')
                              AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.classid = 'pg_proc'::regclass
                                              AND d.objid = p.oid AND d.deptype = 'e')
                            """);
            Set<String> signatures = functions.stream()
                    .map(row -> Objects.toString(row.get("signature")))
                    .collect(Collectors.toSet());
            assertThat(signatures)
                    .as("definer functions the application role can call")
                    .isEqualTo(ALLOWED);
            assertThat(functions).allSatisfy(row -> {
                String signature = Objects.toString(row.get("signature"));
                assertThat(row.get("owner")).as("owner of %s", signature).isEqualTo("hephaestus_owner");
                assertThat(Boolean.TRUE.equals(row.get("pinned")))
                        .as("%s pins search_path=pg_catalog, pg_temp", signature)
                        .isTrue();
                assertThat(Boolean.TRUE.equals(row.get("public_calls")))
                        .as("PUBLIC may call %s", signature)
                        .isFalse();
            });
        }
    }

    private static Connection connect(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
    }

    private static JdbcTemplate jdbc(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }
}
