package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationSchema;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationSchema.Policy;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTables;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Table;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PersonTableRlsCompletenessTest extends BaseIntegrationTest {
    private static final String OWNER_POLICY = "(account_id = current_owner_account())";
    private static final String REQUIRED_WORKSPACE = "(workspace_id = required_workspace())";
    private static final String OWNERLESS_POLICY = "(NOT (workspace_id IS DISTINCT FROM workspace_or_none()))";
    private static final String WORKSPACE_POLICY = "(workspace_id = current_owner_workspace())";
    private static final String WORKSPACE_OR_PERSON = "(workspace_id = workspace_or_person())";
    private static final String WORKSPACE_OR_ACCOUNT = "(workspace_id = workspace_or_account())";
    private static final String SHARED_POLICY = "(workspace_id = COALESCE(current_owner_workspace(), workspace_id))";
    // Comment addresses can name the repository owner. A thread actor can be a personal provider account.
    // evidence, problem and finding are read with result, which has no policy.
    // The path of a connected project can name its owner. One answer of GitLab changes the rows of every workspace.
    // The settings of a GitLab group name no person. A member who reads groups binds no workspace.
    // item_connection links work to its connection and names no person.
    // One event of a provider changes the item of each workspace that reads it.
    private static final Set<String> SHARED_WORKSPACE_TABLES = Set.of(
            "gitlab.connected_project",
            "gitlab.workspace_group_settings",
            "item_connection",
            "item_event",
            "item_event_change");
    private static final String SLACK_PERSON_POLICY = "(((slack_team_id)::text, (slack_user_id)::text) IN ( SELECT"
            + " u.slack_team_id, u.slack_user_id"
            + " FROM current_owner_slack_users() u(slack_team_id, slack_user_id)))";
    private static final List<Policy> ACCOUNT_POLICIES =
            List.of(new Policy("*", "(account_id = required_account())", "(account_id = required_account())"));

    @Autowired
    private EntityManagerFactory entities;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Test
    void shouldHoldEveryMarkedEntityToAnIndexedOwnerPolicyAndInvokerViews() {
        var tables = entities.getMetamodel().getEntities().stream()
                .map(entity -> entity.getJavaType())
                .filter(type -> type.isAnnotationPresent(PersonOwned.class))
                .map(type ->
                        Objects.requireNonNull(type.getAnnotation(Table.class)).name())
                .toList();
        assertThat(tables).isNotEmpty();
        tables.forEach(this::assertSecurity);
    }

    @Test
    void shouldRequireThePolicyOfEveryOwnedTable() throws IOException {
        var missing = new HashSet<String>();
        var protectedTables = jdbc.queryForList("""
                SELECT""" + OwnSchemas.name("c") + """
                FROM pg_class c
                WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                  AND c.relrowsecurity
                  -- A restrictive policy can veto a write, but it does not grant access to an owner.
                  AND EXISTS (SELECT FROM pg_policy p WHERE p.polrelid=c.oid AND p.polpermissive
                              AND p.polname NOT IN ('organization_scope','integration_app_owner'))
                  AND c.relkind IN ('r','p') AND NOT c.relispartition
                """, String.class);
        for (TableScope scope : TableScope.values()) {
            if (scope == TableScope.INSTANCE) {
                String visible = "((organization_id = current_organization()) OR (organization_id IS NULL))";
                String managed = "((organization_id IS NOT NULL) OR first_host())";
                assertPolicies(
                        "integration_app",
                        List.of(
                                new Policy("*", visible, visible),
                                new Policy("restrictive a", null, managed),
                                new Policy("restrictive w", managed, managed),
                                new Policy("restrictive d", managed, null)));
                assertThat(protectedTables.stream()
                                .filter(table -> !table.equals("integration_app"))
                                .toList())
                        .doesNotContainAnyElementsOf(scope.tables());
                continue;
            }
            for (String table : scope.tables()) {
                if (!protectedTables.contains(table)) {
                    missing.add(table);
                    continue;
                }
                switch (scope) {
                    case PERSON -> assertSecurity(table);
                    case WORKSPACE -> assertWorkspaceSecurity(table);
                    case INSTANCE_OR_WORKSPACE, INSTANCE_WORKSPACE_OR_PERSON -> {
                        if (!table.equals("llm_budget")) {
                            assertPolicies(table, List.of(new Policy("*", OWNERLESS_POLICY, OWNERLESS_POLICY)));
                            assertInvokerViews(table);
                            continue;
                        }
                        assertPolicies(
                                table,
                                List.of(
                                        new Policy("*", WORKSPACE_POLICY, WORKSPACE_POLICY),
                                        new Policy("*", "(workspace_id IS NULL)", "(workspace_id IS NULL)"),
                                        new Policy(
                                                "restrictive a",
                                                null,
                                                "((organization_id IS NOT NULL) OR first_host())"),
                                        new Policy(
                                                "restrictive w",
                                                "true",
                                                "((organization_id IS NOT NULL) OR first_host())"),
                                        new Policy("restrictive d", "(organization_id IS NOT NULL)", null)));
                        assertInvokerViews(table);
                    }
                    default -> throw new AssertionError("Declare the owner policy of " + table);
                }
            }
        }
        assertThat(missing)
                .as("Add the policy in the first migration. Remove each protected table from the legacy list.")
                .containsExactlyInAnyOrderElementsOf(
                        Files.readAllLines(Path.of("src/test/resources/architecture/legacy-owner-policies.txt")));
    }

    /*
     * The people of a review are read by their workspace and by themselves, and only they erase themselves. Without a
     * workspace, an account names people only in the trials that it asked for.
     */
    private void assertReviewPeopleSecurity() {
        assertPolicies(
                "review_person",
                List.of(
                        new Policy("r", "(" + WORKSPACE_OR_ACCOUNT + " OR " + OWNER_POLICY + ")", null),
                        new Policy("d", OWNER_POLICY, null),
                        new Policy(
                                "a",
                                null,
                                "(" + WORKSPACE_OR_ACCOUNT
                                        + " OR ((current_owner_workspace() IS NULL) AND (EXISTS ( SELECT"
                                        + " FROM review v WHERE ((v.workspace_id = review_person.workspace_id)"
                                        + " AND (v.id = review_person.review_id)"
                                        + " AND ((v.kind)::text = 'TRIAL'::text)"
                                        + " AND (v.requested_by_id = current_owner_account()))))))")));
        assertInvokerViews("review_person");
    }

    private void assertWorkspaceSecurity(String table) {
        if (table.equals("github.workspace_organization") || table.equals("gitlab.workspace_group")) {
            // A purge checks if another workspace still uses a root. Only IDs are visible across workspaces.
            assertThat(jdbc.queryForList("""
                    SELECT attname FROM pg_attribute WHERE attrelid = to_regclass(?)
                        AND attnum > 0 AND NOT attisdropped
                    """, String.class, table))
                    .containsExactlyInAnyOrder(
                            table.startsWith("github") ? "organization_id" : "group_id",
                            "workspace_id",
                            "connection_id");
            assertPolicies(
                    table,
                    List.of(new Policy("*", REQUIRED_WORKSPACE, REQUIRED_WORKSPACE), new Policy("r", "true", null)));
            assertInvokerViews(table);
            return;
        }
        if (table.equals("review_person")) {
            assertReviewPeopleSecurity();
            return;
        }
        if (table.equals("slack.channel_member") || table.equals("slack.team_member")) {
            // The workspace owns the rows. A person's request reads and deletes the rows of their Slack users, and
            // never writes.
            assertPolicies(
                    table,
                    List.of(
                            new Policy("*", WORKSPACE_OR_PERSON, WORKSPACE_OR_PERSON),
                            new Policy("r", SLACK_PERSON_POLICY, null),
                            new Policy("d", SLACK_PERSON_POLICY, null)));
            assertInvokerViews(table);
            return;
        }
        if (table.equals("connection_member")
                || table.equals("personal_message_place")
                || table.equals("personal_message_delivery")
                || table.equals("recurring_feedback")
                || table.equals("feedback_response")
                || table.equals("slack.direct_message_grant")) {
            assertPolicies(
                    table,
                    List.of(
                            new Policy("*", WORKSPACE_OR_ACCOUNT, WORKSPACE_OR_ACCOUNT),
                            new Policy("r", OWNER_POLICY, null),
                            new Policy("d", OWNER_POLICY, null)));
            assertInvokerViews(table);
            return;
        }
        if (table.equals("gitlab.group")) {
            // A membership is visible only with its group. The function names the groups of the bound person only.
            assertPolicies(
                    table,
                    List.of(
                            new Policy("*", WORKSPACE_OR_PERSON, WORKSPACE_OR_PERSON),
                            new Policy(
                                    "r",
                                    "(id IN ( SELECT p.group_id FROM person_gitlab_groups() p(group_id)))",
                                    null)));
            assertInvokerViews(table);
            return;
        }
        if (table.equals("recurring_feedback_basis")) {
            // The export leaves out the words while the erasure of a source runs, so it reads which sources they have.
            assertPolicies(
                    table,
                    List.of(
                            new Policy("*", WORKSPACE_OR_ACCOUNT, WORKSPACE_OR_ACCOUNT),
                            new Policy(
                                    "r",
                                    "(recurring_feedback_id IN ( SELECT f.id FROM recurring_feedback f WHERE (f.account_id"
                                            + " = current_owner_account())))",
                                    null)));
            assertInvokerViews(table);
            return;
        }
        if (table.equals("artifact")) {
            // After workspace deletion the bucket cleanup can still finish a row with no metadata or object key.
            String policy =
                    "((workspace_id = required_workspace()) OR (((state)::text = ANY ((ARRAY['deleted'::character"
                            + " varying, 'expired'::character varying])::text[])) AND (metadata IS NULL) AND (object_key IS NULL)"
                            + " AND (workspace_id = (NULLIF(current_setting('hephaestus.owner_workspace'::text, true),"
                            + " ''::text))::bigint)))";
            assertPolicies(table, List.of(new Policy("*", policy, policy)));
            assertInvokerViews(table);
            return;
        }
        if (table.equals("session")) {
            // A person who left a workspace still exports and erases the session that they have there.
            String policy =
                    "((" + WORKSPACE_OR_ACCOUNT + " AND (current_owner_board() IS NULL)) OR " + OWNER_POLICY + ")";
            assertPolicies(table, List.of(new Policy("*", policy, policy)));
            assertInvokerViews(table);
            return;
        }
        String policy = SHARED_WORKSPACE_TABLES.contains(table) ? SHARED_POLICY : REQUIRED_WORKSPACE;
        for (var catalog : catalogs) {
            if (!(catalog instanceof IntegrationTables tool)) continue;
            for (var declaration : tool.tables()) {
                if (!declaration.table().equals(table)) continue;
                var schema = new IntegrationSchema(jdbc);
                String name = table.substring(0, table.indexOf('.')).toUpperCase(Locale.ROOT);
                if (SHARED_WORKSPACE_TABLES.contains(table)) schema.checkPolicies(declaration, name, SHARED_POLICY);
                else schema.checkPolicies(declaration, name);
                assertInvokerViews(table);
                return;
            }
        }
        assertPolicies(table, List.of(new Policy("*", policy, policy)));
        assertInvokerViews(table);
    }

    @Test
    void shouldRequireTheWorkspaceForBothReadsAndWrites() {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("CREATE TABLE public.workspace_policy_fixture (workspace_id bigint NOT NULL)");
        try {
            owner.execute("""
                    ALTER TABLE public.workspace_policy_fixture ENABLE ROW LEVEL SECURITY;
                    CREATE POLICY workspace_owner ON public.workspace_policy_fixture TO hephaestus_app
                        USING (workspace_id = (SELECT public.required_workspace())) WITH CHECK (true)
                    """);
            assertThatThrownBy(() -> assertWorkspaceSecurity("workspace_policy_fixture"))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("owner policy");
            owner.execute("""
                    ALTER POLICY workspace_owner ON public.workspace_policy_fixture
                        WITH CHECK (workspace_id = (SELECT public.required_workspace()))
                    """);
            assertWorkspaceSecurity("workspace_policy_fixture");
            owner.execute("""
                    ALTER POLICY workspace_owner ON public.workspace_policy_fixture
                        USING (workspace_id = coalesce(public.current_owner_workspace(), workspace_id))
                        WITH CHECK (workspace_id = coalesce(public.current_owner_workspace(), workspace_id))
                    """);
            assertThatThrownBy(() -> assertWorkspaceSecurity("workspace_policy_fixture"))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("owner policy");
        } finally {
            owner.execute("DROP TABLE public.workspace_policy_fixture");
        }
    }

    @Test
    void shouldRefuseAMissingPolicyIndexOrInvokerSecurity() {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("CREATE TABLE public.person_policy_fixture (account_id bigint NOT NULL)");
        try {
            assertThatThrownBy(() -> assertSecurity("person_policy_fixture"))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("owner policy");
            owner.execute("""
                ALTER TABLE public.person_policy_fixture ENABLE ROW LEVEL SECURITY;
                CREATE POLICY fixture_owner ON public.person_policy_fixture TO hephaestus_app
                    USING (account_id = (SELECT public.required_account()))
                    WITH CHECK (account_id = (SELECT public.required_account()))
                """);
            shouldRejectIncompletePolicy(owner);
            owner.execute("""
                CREATE INDEX fixture_partial_idx ON public.person_policy_fixture(account_id) WHERE account_id > 10
                """);
            assertFixtureRefused("owner index");
            owner.execute("""
                CREATE INDEX fixture_owner_idx ON public.person_policy_fixture(account_id);
                CREATE VIEW public.person_policy_fixture_view AS SELECT * FROM public.person_policy_fixture
                """);
            assertFixtureRefused("dependent views");
            owner.execute("ALTER VIEW public.person_policy_fixture_view SET (security_invoker = on)");
            assertSecurity("person_policy_fixture");
            owner.execute("""
                CREATE VIEW public.person_policy_fixture_nested_view AS SELECT * FROM public.person_policy_fixture_view
                """);
            assertFixtureRefused("dependent views");
            owner.execute("ALTER VIEW public.person_policy_fixture_nested_view SET (security_invoker = true)");
            assertSecurity("person_policy_fixture");
            owner.execute("CREATE POLICY fixture_read_all ON public.person_policy_fixture USING (true)");
            assertThatThrownBy(() -> assertSecurity("person_policy_fixture"))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("owner policy");
        } finally {
            owner.execute("DROP TABLE public.person_policy_fixture CASCADE");
        }
    }

    private void shouldRejectIncompletePolicy(JdbcTemplate owner) {
        owner.execute("ALTER TABLE public.person_policy_fixture FORCE ROW LEVEL SECURITY");
        assertFixtureRefused("owner policy");
        owner.execute("ALTER TABLE public.person_policy_fixture NO FORCE ROW LEVEL SECURITY");
        owner.execute("ALTER POLICY fixture_owner ON public.person_policy_fixture TO PUBLIC");
        assertFixtureRefused("owner policy");
        owner.execute("ALTER POLICY fixture_owner ON public.person_policy_fixture TO hephaestus_app WITH CHECK (true)");
        assertFixtureRefused("owner policy");
        owner.execute("""
            ALTER POLICY fixture_owner ON public.person_policy_fixture
                WITH CHECK (account_id = (SELECT public.required_account()))
            """);
    }

    private void assertFixtureRefused(String reason) {
        assertThatThrownBy(() -> assertSecurity("person_policy_fixture"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(reason);
    }

    private void assertSecurity(String table) {
        assertPolicies(table, ACCOUNT_POLICIES);
        assertThat(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT FROM pg_index i
                JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = i.indkey[0]
                WHERE i.indrelid = to_regclass(?) AND a.attname = 'account_id'
                    AND i.indisvalid AND i.indpred IS NULL
            )
            """, Boolean.class, qualified(table)))
                .as("%s owner index", table)
                .isTrue();

        assertInvokerViews(table);
    }

    private void assertPolicies(String table, List<Policy> expected) {
        new IntegrationSchema(jdbc).assertPolicies(qualified(table), expected);
    }

    private void assertInvokerViews(String table) {
        assertThat(jdbc.queryForList("""
            WITH RECURSIVE dependents(oid) AS (
                SELECT to_regclass(?)::oid
                UNION
                SELECT dependent_view.oid
                FROM dependents parent
                JOIN pg_depend d ON d.refclassid = 'pg_class'::regclass AND d.refobjid = parent.oid
                JOIN pg_rewrite r ON d.classid = 'pg_rewrite'::regclass AND r.oid = d.objid
                JOIN pg_class dependent_view ON dependent_view.oid = r.ev_class AND dependent_view.relkind IN ('v', 'm')
            )
            SELECT v.relname FROM dependents JOIN pg_class v USING (oid)
            WHERE v.relkind = 'm' OR (v.relkind = 'v' AND NOT EXISTS (
                SELECT FROM pg_options_to_table(v.reloptions)
                WHERE option_name = 'security_invoker' AND CAST(option_value AS boolean)
            ))
            """, String.class, qualified(table)))
                .as("%s dependent views can bypass the owner policy", table)
                .isEmpty();
    }

    // The tables of a tool are named with its schema.
    private static String qualified(String table) {
        return table.contains(".") ? table : "public." + table;
    }
}
