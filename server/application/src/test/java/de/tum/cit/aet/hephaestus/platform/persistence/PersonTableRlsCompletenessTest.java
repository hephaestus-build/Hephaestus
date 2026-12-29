package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Table;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PersonTableRlsCompletenessTest extends BaseIntegrationTest {
    private static final String OWNER_POLICY = "(account_id = current_owner_account())";
    private static final String WORKSPACE_POLICY = "(workspace_id = current_owner_workspace())";
    private static final String SHARED_POLICY = "(workspace_id = COALESCE(current_owner_workspace(), workspace_id))";
    // Comment addresses can name the repository owner. A thread actor can be a personal provider account.
    // practice_version_use has no names.
    private static final Set<String> SHARED_WORKSPACE_TABLES =
            Set.of("captured_work", "comment_placement", "practice_version_use", "thread_message");
    private static final String BOARD_OWNER = "(" + WORKSPACE_POLICY + " AND (board_id = current_owner_board()))";
    private static final String PERSONAL_POLICY =
            "(((owner_kind)::text = 'PERSONAL'::text) AND (account_id = current_owner_account()))";
    private static final String BOARD_POLICY = "(((owner_kind)::text = 'BOARD'::text)"
            + " AND (workspace_id = current_owner_workspace()) AND (board_id = current_owner_board()))";

    private static final String WORK_PLACE_POLICY = "(((owner_kind)::text = 'WORK_PLACE'::text)"
            + " AND (workspace_id = current_owner_workspace()) AND (work_place_id = current_owner_work_place()))";

    private static final List<Policy> ACCOUNT_POLICIES = List.of(new Policy("*", OWNER_POLICY, OWNER_POLICY));

    /** The mentor's rows that only a person owns. */
    private static final List<Policy> PERSON_POLICIES = List.of(new Policy("*", PERSONAL_POLICY, PERSONAL_POLICY));

    /** A person's rows answer to the bound account, and a board's to the bound workspace and board. */
    private static final List<Policy> PERSON_OR_BOARD_POLICIES =
            List.of(new Policy("*", PERSONAL_POLICY, PERSONAL_POLICY), new Policy("*", BOARD_POLICY, BOARD_POLICY));

    /**
     * A sealed review's event, request and attempts may also be a work place's (ADR 0160, amendment of 2026-12-08):
     * they answer to the bound workspace and work place, and no person's or board's binding shows them.
     */
    private static final List<Policy> PERSON_BOARD_OR_WORK_PLACE_POLICIES = List.of(
            new Policy("*", PERSONAL_POLICY, PERSONAL_POLICY),
            new Policy("*", BOARD_POLICY, BOARD_POLICY),
            new Policy("*", WORK_PLACE_POLICY, WORK_PLACE_POLICY));

    private static final Set<String> WORK_PLACE_TABLES = Set.of("mentor_attempt", "mentor_event", "mentor_request");

    private static final Set<String> PERSON_ONLY_TABLES = Set.of("mentor_effect", "mentor_source");

    @Autowired
    private EntityManagerFactory entities;

    @Autowired
    private JdbcTemplate jdbc;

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
                SELECT c.relname FROM pg_class c
                WHERE c.relnamespace = 'public'::regnamespace AND c.relrowsecurity
                  AND c.relkind IN ('r','p') AND NOT c.relispartition
                """, String.class);
        for (TableScope scope : TableScope.values()) {
            if (scope == TableScope.INSTANCE) {
                assertThat(protectedTables).doesNotContainAnyElementsOf(scope.tables());
                continue;
            }
            for (String table : scope.tables()) {
                if (!protectedTables.contains(table)) {
                    missing.add(table);
                    continue;
                }
                switch (scope) {
                    case PERSON, PERSON_OR_AUDIENCE -> assertSecurity(table);
                    case WORKSPACE -> assertWorkspaceSecurity(table);
                    case INSTANCE_OR_WORKSPACE -> {
                        assertThat(table).isEqualTo("llm_budget");
                        assertPolicies(
                                table,
                                List.of(
                                        new Policy("*", WORKSPACE_POLICY, WORKSPACE_POLICY),
                                        new Policy("*", "(workspace_id IS NULL)", "(workspace_id IS NULL)")));
                        assertInvokerViews(table);
                    }
                    case BOARD -> {
                        assertPolicies(table, List.of(new Policy("*", BOARD_OWNER, BOARD_OWNER)));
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

    /**
     * The people of a review are read by their workspace and by themselves, and only they erase themselves. Without a
     * workspace, an account names people only in the trials that it asked for.
     */
    private void assertReviewPeopleSecurity() {
        assertPolicies(
                "review_person",
                List.of(
                        new Policy("r", "(" + WORKSPACE_POLICY + " OR " + OWNER_POLICY + ")", null),
                        new Policy("d", OWNER_POLICY, null),
                        new Policy(
                                "a",
                                null,
                                "(" + WORKSPACE_POLICY + " OR ((current_owner_workspace() IS NULL) AND (EXISTS ( SELECT"
                                        + " FROM review v WHERE ((v.workspace_id = review_person.workspace_id)"
                                        + " AND (v.id = review_person.review_id)"
                                        + " AND ((v.kind)::text = 'TRIAL'::text)"
                                        + " AND (v.requested_by_id = current_owner_account()))))))")));
        assertInvokerViews("review_person");
    }

    private void assertWorkspaceSecurity(String table) {
        if (table.equals("review_person")) {
            assertReviewPeopleSecurity();
            return;
        }
        String policy = SHARED_WORKSPACE_TABLES.contains(table) ? SHARED_POLICY : WORKSPACE_POLICY;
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
                        USING (workspace_id = public.current_owner_workspace()) WITH CHECK (true)
                    """);
            assertThatThrownBy(() -> assertWorkspaceSecurity("workspace_policy_fixture"))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("owner policy");
            owner.execute("""
                    ALTER POLICY workspace_owner ON public.workspace_policy_fixture
                        WITH CHECK (workspace_id = public.current_owner_workspace())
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
                    USING (account_id = public.current_owner_account())
                    WITH CHECK (account_id = public.current_owner_account())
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
                WITH CHECK (account_id = public.current_owner_account())
            """);
    }

    private void assertFixtureRefused(String reason) {
        assertThatThrownBy(() -> assertSecurity("person_policy_fixture"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(reason);
    }

    private void assertSecurity(String table) {
        var expected = WORK_PLACE_TABLES.contains(table)
                ? PERSON_BOARD_OR_WORK_PLACE_POLICIES
                : PERSON_ONLY_TABLES.contains(table)
                        ? PERSON_POLICIES
                        : TableScope.PERSON_OR_AUDIENCE.tables().contains(table)
                                ? PERSON_OR_BOARD_POLICIES
                                : ACCOUNT_POLICIES;
        assertPolicies(table, expected);
        assertThat(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT FROM pg_index i
                JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = i.indkey[0]
                WHERE i.indrelid = to_regclass(?) AND a.attname = 'account_id'
                    AND i.indisvalid AND i.indpred IS NULL
            )
            """, Boolean.class, "public." + table))
                .as("%s owner index", table)
                .isTrue();

        assertInvokerViews(table);
    }

    private void assertPolicies(String table, List<Policy> expected) {
        assertThat(jdbc.query(
                        """
            SELECT CASE WHEN c.relrowsecurity AND NOT c.relforcerowsecurity
                            AND p.polroles = ARRAY['hephaestus_app'::regrole::oid]
                        THEN (CASE WHEN p.polpermissive THEN '' ELSE 'restrictive ' END) || p.polcmd::text
                        ELSE 'unenforced' END AS command,
                   regexp_replace(pg_get_expr(p.polqual, c.oid), '\\s+', ' ', 'g') AS qual,
                   regexp_replace(pg_get_expr(p.polwithcheck, c.oid), '\\s+', ' ', 'g') AS check_expression
            FROM pg_class c JOIN pg_policy p ON p.polrelid = c.oid
            WHERE c.oid = to_regclass(?)
            """,
                        (row, number) -> new Policy(
                                Objects.requireNonNull(row.getString("command")),
                                row.getString("qual"),
                                row.getString("check_expression")),
                        "public." + table))
                .as("%s owner policy", table)
                .containsExactlyInAnyOrderElementsOf(expected);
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
            """, String.class, "public." + table))
                .as("%s dependent views can bypass the owner policy", table)
                .isEmpty();
    }

    private record Policy(
            String command,
            @Nullable String using,
            @Nullable String check) {}
}
