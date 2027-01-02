package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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
            "public.action_backlog(p_kinds text[])",
            "public.blocked_action_lanes()",
            "public.oldest_pending_action_check()",
            "public.last_action_attempt(p_kind text)",
            "public.claim_agent_actions(p_limit integer, p_lease bigint, p_once text[], p_kinds text[])",
            "public.stale_agent_actions(p_once text[], p_kinds text[], p_limit integer)",
            "public.action_place(p_id uuid)",
            "public.claim_action_checks(p_limit integer, p_lease bigint, p_check text[])",
            "public.suppressible_actions(p_kinds text[], p_limit integer)",
            "public.connection_places(p_kind text)",
            "public.scm_credential_is_active(p_connection_id bigint, p_generation bigint)",
            "public.workspaces_following(p_path text, p_kind text)",
            "public.scm_item_places(p_ids bigint[])",
            "public.item_event_page(p_after timestamp with time zone, p_id uuid, p_until timestamp with time zone, p_inclusive boolean, p_limit integer)",
            "public.claim_item_pins(p_now timestamp with time zone, p_cutoff timestamp with time zone, p_next timestamp with time zone, p_batch integer)",
            "github.connections_of_repositories(p_server bigint, p_natives bigint[])",
            "github.organization_is_linked(p_organization bigint)",
            "public.waiting_sync_jobs(p_kinds text[])",
            "public.lost_sync_jobs(p_silence interval)",
            "github.team_awaits_sync(p_team bigint)",
            "public.operation_owners(p_operations uuid[])",
            "public.provider_resource_is_own_or_orphan(p_operation uuid)",
            "public.workspaces_to_reencrypt(p_version integer)",
            "public.claim_provider_event(p_seconds bigint, p_providers text[], p_full text, p_allowance integer, p_relax boolean, p_served text[], p_keys text[], p_skipped bigint[], p_after_time timestamp with time zone, p_after_id bigint)",
            "public.reap_provider_events(p_attempts integer)",
            "public.provider_event_backlog()",
            "public.mark_restored_actions(held timestamp with time zone, kinds text[])",
            "public.lift_restore_barrier()",
            "public.restore_hold_events(p_actor bigint)",
            "public.restore_email_counts(p_actor bigint, held timestamp with time zone)",
            "public.unsubscribe_email(p_token text)",
            "public.provider_resource_has_owner(p_operation uuid)",
            "public.app_dependents(p_app uuid)",
            "public.audit_first_admin(p_created boolean)",
            "public.emergency_actors(p_workspace bigint)",
            "public.emergency_route(p_workspace bigint, p_actor bigint)",
            "public.finish_organization_erasure()",
            "public.erase_personal_space_audit(p_workspace bigint)",
            "public.forget_passkeys(p_organization bigint)",
            "public.runtime_workspace_organization(p_workspace bigint)",
            "public.matching_items(ws bigint, source bigint, terms text)",
            "public.evaluation_owners()",
            "public.evaluation_case_reviews(cases uuid[])",
            "public.person_evaluation_cases(person_account bigint, people jsonb, repositories bigint[], roles jsonb)",
            "public.erase_evaluation_cases(ws bigint, cases uuid[])",
            "public.erase_evaluation_case_sources(ws bigint, kinds text, items bigint[])",
            "public.captured_version_facts(workspace bigint, works bigint[], versions uuid[], row_lock text)",
            "public.review_people(ws bigint, review_key uuid)",
            "public.reassign_review_people(claimed bigint, unclaimed bigint)",
            "public.record_review_feedback(p_workspace bigint, p_review uuid, p_audience character varying,"
                    + " p_account bigint, p_state character varying, p_reason character varying, may_create boolean)",
            "public.settled_review_occasions(ws bigint, work_id bigint, event_keys uuid[])",
            "public.oldest_open_question()",
            "public.oldest_review_wake()",
            "public.unfinished_review_occasions(workspace_ids bigint[], lapse interval, enabled boolean)",
            "public.recorded_review_occasions(event_keys uuid[])",
            "public.due_review_occasions(due timestamp with time zone, expired timestamp with time zone, retired timestamp with time zone, enabled boolean, max_rows integer, skip_rows integer)",
            "public.person_review_feedback()",
            "public.person_plan_rows(p_table text)",
            "public.tool_person_rows(target regclass, role_column name, tool text)",
            "public.tool_person_subjects(tool text, link bigint)",
            "public.person_gitlab_groups()",
            "public.erase_person_plan_rows(p_table text)",
            "public.person_resting_comments(p_writers text[], p_looked text[])",
            "public.hold_person_resting_comments(p_writers text[], p_looked text[])",
            "public.erase_person_resting_comments(p_writers text[])",
            "public.claim_person_plan_rows(p_unclaimed bigint, p_claimed bigint)",
            "public.workspaces_with_models()",
            "public.runtime_capacity(pool bigint, p_workspace bigint, run uuid)",
            "public.workspaces_with_quiet_over(p_now timestamp with time zone)",
            "public.workspaces_with_session_moments(p_now timestamp with time zone)",
            "public.erase_person_review_feedback()",
            "public.delete_workflows(p_workspace bigint)",
            "public.take_sessions(rule text, subject_id bigint, other_id bigint)",
            "public.mentoring_switches(p_workspace bigint, p_connection bigint)",
            "public.workspace_review_scope(p_workspace bigint)",
            "public.llm_organization_totals(p_month date)",
            "public.llm_workspace_budgets(p_workspace bigint, lock_purse text)",
            "github.repository_reader_keys(identities jsonb)",
            "gitlab.project_reader_keys(identities jsonb)",
            "gitlab.erase_project_readers(identities jsonb)",
            "gitlab.connections_of_project(p_provider bigint, p_native bigint)",
            "gitlab.forget_project_readers(p_provider bigint, p_projects bigint[], p_readers bigint[])",
            "gitlab.move_connected_projects(p_provider bigint, p_native bigint, p_from text)",
            "gitlab.narrow_connected_projects(p_server_id bigint, p_native_id bigint)",
            "gitlab.projects_given_by_group(p_group bigint, p_user_ids bigint[])",
            "github.end_repository_listings(p_provider bigint, p_native bigint)",
            "github.forget_repository_reader(p_provider bigint, p_repositories bigint[], p_reader bigint)",
            "github.move_connected_repositories(p_provider bigint, p_native bigint, p_from text)",
            "github.narrow_connected_repositories(p_server_id bigint, p_native_id bigint)",
            "github.erase_repository_readers(identities jsonb)",
            "public.connection_webhook_holders(p_target text, p_native_id text)",
            "public.connection_webhook_recorded()",
            "public.erase_person_programs()",
            "public.maintain_auth_event_partitions()",
            "public.outcome_names(ids bigint[])",
            "public.own_programs(p_workspace bigint, p_held uuid)",
            "public.person_programs()",
            "public.erase_person_workflow_decisions()",
            "public.person_row_sweep(rule text, subject_id bigint, other_id bigint, cutoff timestamp with time zone)");

    // PostgreSQL supplies the affected rows. These functions cannot be called directly.
    private static final Set<String> ROW_TRIGGERS = Set.of(
            "public.clear_item_text", // Clear the words of the item whose discussion or project text changed.
            "public.clear_work_description", // Clear copies under the server ID on the changed issue or request.
            "public.delete_board_feedback_of_source",
            "slack.invalidate_members",
            "public.llm_adjust_charges",
            "public.llm_record_charges");

    // These read rows of every organization. The comment of each function in the database gives the reason.
    private static final Set<String> INSTALLATION = Set.of(
            "public.maintain_auth_event_partitions",
            "public.connection_webhook_recorded",
            "public.provider_resource_has_owner",
            "public.mark_restored_actions",
            "public.lift_restore_barrier");

    @Test
    void shouldRequireAnOrganizationGuardEvenOnDefinersWithoutApplicationGrants() throws SQLException {
        assertOrganizationGuards(INSTALLED);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "comment|true /* organization_id=public.current_organization() */",
                "nullable|public.current_organization() IS NULL OR w.organization_id=public.current_organization()",
                "nullable_owner|public.current_organization() IS NULL OR public.workspace_in_current_organization(c.workspace_id)"
            })
    void shouldRejectAnUnscopedReadEvenInAListedFunction(String probeName, String condition) throws SQLException {
        var probe = TestDatabaseCleanup.copyDatabase("hephaestus_unguarded_" + probeName, INSTALLED);
        try (var connection = connect(PostgreSQLTestContainer.asOwner(probe))) {
            jdbc(connection).execute("""
                    CREATE OR REPLACE FUNCTION public.evaluation_owners()
                    RETURNS TABLE(workspace_id bigint, account_id bigint)
                    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
                        SELECT c.workspace_id,c.account_id FROM public.evaluation_case c
                        JOIN public.workspace w ON w.id=c.workspace_id WHERE %s
                    $$
                    """.formatted(condition));
        }
        assertThatThrownBy(() -> assertOrganizationGuards(probe))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("public.evaluation_owners");
    }

    @Test
    void shouldRejectAnUnsubscribeWithoutTheTokenMatch() throws SQLException {
        var probe = TestDatabaseCleanup.copyDatabase("hephaestus_unscoped_unsubscribe", INSTALLED);
        try (var connection = connect(PostgreSQLTestContainer.asOwner(probe))) {
            jdbc(connection).execute("""
                    CREATE OR REPLACE FUNCTION public.unsubscribe_email(p_token text) RETURNS bigint
                    LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
                        UPDATE public.notification_subscription SET enabled = false, version = version + 1
                        WHERE enabled AND unsubscribe_token_hash IS NOT NULL RETURNING account_id
                    $$
                    """);
        }
        assertThatThrownBy(() -> assertOrganizationGuards(probe))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("public.unsubscribe_email");
    }

    @Test
    void shouldRejectAFunctionThatTakesAWorkspaceAndComparesOnlyTheOrganization() throws SQLException {
        var probe = TestDatabaseCleanup.copyDatabase("hephaestus_any_workspace", INSTALLED);
        try (var connection = connect(PostgreSQLTestContainer.asOwner(probe))) {
            jdbc(connection).execute("""
                    CREATE FUNCTION public.definer_probe(first_workspace_id bigint) RETURNS bigint
                    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
                        SELECT count(*) FROM public.review r WHERE r.workspace_id = first_workspace_id
                          AND public.workspace_in_current_organization(r.workspace_id)
                    $$
                    """);
        }
        assertThatThrownBy(() -> assertOrganizationGuards(probe))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("workspace guard in public.definer_probe");
    }

    /** With no organization bound, a silent function finds no row, and its caller takes that for an answer. */
    @Test
    void shouldRefuseEachCallWithoutAnOrganizationUnlessTheFunctionSaysWhyItMayRun() throws SQLException {
        assertRefusedWithoutAnOrganization(INSTALLED);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "SELECT count(*) FROM public.review WHERE public.workspace_in_current_organization(workspace_id)|",
                "SELECT count(*) FROM public.review WHERE workspace_id > public.required_organization()|",
                "SELECT count(*) FROM public.review|Counts reviews",
                "SELECT count(*) FROM public.review|'Runs without an organization: '",
                "SELECT public.required_organization()|Runs without an organization: it does not."
            })
    void shouldFindANewFunctionThatAnswersWithoutAnOrganizationOrGivesAFalseReason(
            String body, @Nullable String comment) throws SQLException {
        var probe = TestDatabaseCleanup.copyDatabase(
                "hephaestus_silent_" + UUID.randomUUID().toString().replace("-", ""), INSTALLED);
        try (var connection = connect(PostgreSQLTestContainer.asOwner(probe))) {
            jdbc(connection).execute("""
                    CREATE FUNCTION gitlab.definer_probe(only_first boolean) RETURNS bigint
                    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$ %s $$;
                    COMMENT ON FUNCTION gitlab.definer_probe(boolean) IS %s
                    """.formatted(body, comment == null ? "NULL" : "'" + comment + "'"));
        }
        assertThatThrownBy(() -> assertRefusedWithoutAnOrganization(probe))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("gitlab.definer_probe");
    }

    /**
     * Calls each function as the owner, so this also covers one that only a trigger or another function calls. A trigger
     * function takes its owner from the changed row and cannot be called.
     */
    private static void assertRefusedWithoutAnOrganization(TestDatabase database) throws SQLException {
        try (var connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            connection.setAutoCommit(false);
            var owner = jdbc(connection);
            var functions = owner.queryForList("""
                    SELECT p.oid::regprocedure::text AS name,
                           format('SELECT %s(%s)', p.oid::regproc,
                               (SELECT string_agg('NULL::' || format_type(a.type, NULL), ',' ORDER BY a.place)
                                FROM unnest(p.proargtypes) WITH ORDINALITY AS a(type, place))) AS call,
                           obj_description(p.oid, 'pg_proc') ~ '^Runs without an organization: \\S' AS has_reason,
                           p.prosrc ~ 'required_organization\\(' AS requires_one
                    FROM pg_proc p
                    WHERE p.prosecdef AND p.prorettype <> 'trigger'::regtype AND p.pronamespace IN""" + OwnSchemas.OIDS + """
                      AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.classid = 'pg_proc'::regclass
                                      AND d.objid = p.oid AND d.deptype = 'e')
                    """);
            assertThat(functions).isNotEmpty().allSatisfy(function -> {
                String name = Objects.toString(function.get("name"));
                if (Boolean.TRUE.equals(function.get("has_reason"))) {
                    assertThat(function.get("requires_one"))
                            .as("%s says that it runs without an organization", name)
                            .isEqualTo(false);
                    return;
                }
                try {
                    assertThatThrownBy(() -> owner.execute(Objects.toString(function.get("call"))))
                            .as("%s without an organization", name)
                            .hasStackTraceContaining("no organization is bound");
                } finally {
                    connection.rollback();
                }
            });
        }
    }

    /**
     * A change of a shared row can concern each workspace that holds its copy. A trigger that reads the rows of a
     * workspace as the caller finds only the one that is bound, and leaves the other workspaces as they were.
     */
    @Test
    void shouldReachEveryWorkspaceFromTheTriggersOfASharedTable() throws SQLException {
        assertSharedTriggersReachEveryWorkspace(INSTALLED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PERFORM FROM public.review", "PERFORM public.definer_probe_step()"})
    void shouldRejectATriggerOfASharedTableThatReadsAsItsCaller(String body) throws SQLException {
        var probe = TestDatabaseCleanup.copyDatabase(
                "hephaestus_shared_trigger_" + (body.contains("step") ? "called" : "direct"), INSTALLED);
        try (var connection = connect(PostgreSQLTestContainer.asOwner(probe))) {
            jdbc(connection).execute("""
                    CREATE FUNCTION public.definer_probe_step() RETURNS bigint LANGUAGE sql
                        AS $$ SELECT count(*) FROM public.review $$;
                    CREATE FUNCTION public.definer_probe() RETURNS trigger LANGUAGE plpgsql
                        AS $$ BEGIN %s; RETURN NULL; END $$;
                    CREATE TRIGGER definer_probe AFTER UPDATE ON github.repository
                        FOR EACH ROW EXECUTE FUNCTION public.definer_probe();
                    """.formatted(body));
        }
        assertThatThrownBy(() -> assertSharedTriggersReachEveryWorkspace(probe))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("github.repository definer_probe");
    }

    private static void assertSharedTriggersReachEveryWorkspace(TestDatabase database) throws SQLException {
        try (var connection = connect(database)) {
            assertThat(jdbc(connection).queryForList("""
                    WITH RECURSIVE owned AS (
                        SELECT c.oid, n.nspname, c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                        WHERE EXISTS (SELECT FROM pg_policy p WHERE p.polrelid = c.oid
                                      AND pg_get_expr(p.polqual, p.polrelid) ~ 'required_workspace\\(|workspace_or_')
                    ), routine AS (
                        SELECT p.oid, n.nspname || '.' || p.proname AS name,
                               regexp_replace(p.prosrc, '--[^\n]*', '', 'g') AS body
                        FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                        WHERE NOT p.prosecdef AND n.oid IN""" + OwnSchemas.OIDS + """
                          AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.classid = 'pg_proc'::regclass
                                          AND d.objid = p.oid AND d.deptype = 'e')
                    ), reached AS (
                        SELECT t.tgrelid::regclass || ' ' || t.tgname AS trigger, r.oid, r.name AS path, r.body
                        FROM pg_trigger t JOIN routine r ON r.oid = t.tgfoid JOIN pg_class c ON c.oid = t.tgrelid
                        WHERE NOT t.tgisinternal AND NOT c.relispartition AND t.tgrelid NOT IN (SELECT oid FROM owned)
                        UNION
                        SELECT x.trigger, r.oid, x.path || ' > ' || r.name, r.body
                        FROM reached x JOIN routine r ON x.path !~ (r.name || '\\M')
                            AND x.body ~ (replace(r.name, '.', '\\.') || '\\(')
                    )
                    SELECT DISTINCT x.trigger || ': ' || x.path || ' reads ' || o.nspname || '.' || o.relname
                    FROM reached x JOIN owned o ON x.body ~* ('\\m(from|join|update|into|using)\\s+(only\\s+)?'
                        || CASE WHEN o.nspname = 'public' THEN '(public\\.)?' ELSE o.nspname || '\\.' END
                        || '"?' || o.relname || '"?(\\s|;|\\)|$)')
                    """, String.class))
                    .as("triggers of a shared table that see only the bound workspace")
                    .isEmpty();
        }
    }

    private static void assertOrganizationGuards(TestDatabase database) throws SQLException {
        try (var connection = connect(database)) {
            var functions = jdbc(connection).queryForList("""
                    SELECT n.nspname || '.' || p.proname AS name, p.prosrc AS body,
                           p.prorettype = 'trigger'::regtype AS is_trigger, p.prosecdef AS definer,
                           pg_get_function_identity_arguments(p.oid) ~ '(^|[ _])(ws|workspaces?)(_ids?)? '
                               AS takes_workspace
                    FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                    WHERE (p.prosecdef OR (starts_with(p.proname, 'erasure_') AND 'target'=ANY(p.proargnames)))
                      AND n.nspname NOT IN ('pg_catalog', 'information_schema')
                      AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.classid = 'pg_proc'::regclass
                                      AND d.objid = p.oid AND d.deptype = 'e')
                    """);
            assertThat(functions).isNotEmpty().allSatisfy(row -> {
                String name = Objects.toString(row.get("name"));
                if (ROW_TRIGGERS.contains(name)) {
                    assertThat(row.get("is_trigger")).as(name).isEqualTo(true);
                    return;
                }
                if (INSTALLATION.contains(name)) return;
                String body = Objects.toString(row.get("body"))
                        .toLowerCase(Locale.ROOT)
                        .replaceAll("(?s)/\\*.*?\\*/|--[^\\n]*", "")
                        .replaceAll("\\s+", " ");
                var guard = assertThat(body).as("organization guard in %s", name);
                if (Boolean.FALSE.equals(row.get("definer"))) {
                    guard.doesNotContain("current_organization()", "target is null or");
                    if (name.equals("public.erasure_organizations_remove"))
                        guard.contains("delete from public.organization where id=target");
                    else guard.containsPattern("organization_id *= *target\\b");
                    return;
                }
                // A step bound to one workspace cannot name another. Only the callback of a runtime asks with no
                // organization.
                if (Boolean.TRUE.equals(row.get("takes_workspace")))
                    assertThat(body)
                            .as("workspace guard in %s", name)
                            .containsPattern("public\\.may_act_on_workspace\\("
                                    + "|public\\.current_owner_workspace\\(\\)"
                                    + "|public\\.current_organization\\(\\) is null and .*runtime_callback");
                switch (name) {
                    case "public.person_row_sweep" ->
                        guard.contains(
                                "target := public.current_organization(); perform public.erasure_organizations_lock_workspace(target, subject_id)",
                                "target := public.current_organization(); changed := public.erasure_accounts_expire_exports(target, cutoff)",
                                "target := public.current_organization(); spaces := public.erasure_organizations_workspaces(target)",
                                "target := public.current_organization(); perform public.erasure_accounts_lock_pair(target, subject_id, other_id)",
                                "if pg_catalog.pg_trigger_depth() = 0 then raise exception");
                    case "public.finish_organization_erasure" ->
                        guard.contains(
                                        "target bigint := public.current_organization()",
                                        "if not public.erasure_organizations_lock_due(target) then return false",
                                        "if not public.erasure_accounts_ready(target) then return false",
                                        "spaces := public.erasure_organizations_workspaces(target)",
                                        "people := public.erasure_accounts_people(target)",
                                        "servers := public.erasure_accounts_servers(target)")
                                .doesNotContain("target :=");
                    // An email link has no session. Only the matching token can disable the subscription.
                    case "public.unsubscribe_email" ->
                        guard.startsWith(" update public.notification_subscription set enabled = false,")
                                .endsWith(
                                        " where enabled and unsubscribe_token_hash = encode(sha256(convert_to(p_token, 'utf8')), 'hex') returning account_id ");
                    // The callback must identify the workspace owner before it can bind it.
                    case "public.runtime_workspace_organization" ->
                        guard.contains(
                                "public.current_organization() is null",
                                "current_setting('hephaestus.runtime_callback'");
                    case "public.connection_webhook_holders" ->
                        guard.contains(
                                "public.current_organization() is null or w.organization_id = public.current_organization()");
                    // Only the first host can forget the passkeys of an organization, and never its own.
                    case "public.forget_passkeys" ->
                        guard.contains("select public.remove_organization_passkeys(o.id) from public.organization o"
                                + " where o.id=p_organization and not o.first_organization and public.first_host()");
                    case "public.restore_email_counts" ->
                        guard.endsWith(
                                " and public.first_host() and public.active_instance_admin(p_actor, public.current_organization()) ");
                    case "public.oldest_open_question" ->
                        guard.doesNotContain("public.current_organization() is null or")
                                .contains(
                                        "and public.workspace_runs_practices(n.workspace_id, public.current_organization())");
                    // Installation totals are available only on the first host.
                    case "public.llm_organization_totals" -> guard.contains("public.first_host()");
                    // A first admin appointment or an emergency grant names both the home and target organizations.
                    case "public.audit_first_admin" ->
                        guard.contains(
                                "target bigint := public.current_organization()",
                                "o.first_organization",
                                "t.id=target");
                    case "public.emergency_route" ->
                        guard.contains(
                                "home.first_organization and public.active_instance_admin(g.instance_admin_id,home.id)",
                                "home.id=public.current_organization()",
                                "o.id=public.current_organization()",
                                "g.instance_admin_id=p_actor");
                    case "public.take_sessions" ->
                        guard.contains(
                                "if not public.lock_workspace_for_purge(subject_id) then return",
                                "if not public.account_in_current_organization(subject_id)"
                                        + " or not public.account_in_current_organization(other_id) then");
                    case "public.claim_person_plan_rows" ->
                        guard.contains(
                                "if not public.account_in_current_organization(p_unclaimed)"
                                        + " or not public.account_in_current_organization(p_claimed) then",
                                "public.account_in_current_organization(p_claimed, true)",
                                "public.workspace_in_current_organization(");
                    case "public.reassign_review_people" ->
                        guard.contains("if not public.account_in_current_organization(claimed)"
                                + " or not public.account_in_current_organization(unclaimed) then");
                    // The owner helpers check the organization before returning a key.
                    default ->
                        guard.doesNotContain("public.current_organization() is null or")
                                .containsPattern("organization_id *= *public\\.current_organization\\(\\)"
                                        + "|public\\.(?:workspace_in_current_organization|may_act_on_workspace)\\([a-z0-9$_.]+\\)"
                                        + "|target bigint := public\\.current_organization\\(\\).*organization_id *= *target\\b"
                                        + "|(?:account_id|admin_id) *= *public\\.current_owner_account\\(\\)"
                                        + "|ws is distinct from public\\.current_owner_workspace\\(\\)");
                }
            });
        }
    }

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
