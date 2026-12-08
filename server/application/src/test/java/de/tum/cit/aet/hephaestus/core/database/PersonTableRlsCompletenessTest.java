package de.tum.cit.aet.hephaestus.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Table;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PersonTableRlsCompletenessTest extends BaseIntegrationTest {
    private static final String OWNER_POLICY = "(account_id = current_owner_account())";
    private static final String PERSONAL_POLICY =
            "(((owner_kind)::text = 'PERSONAL'::text) AND (account_id = current_owner_account()))";
    private static final String TEAM_POLICY = "(((owner_kind)::text = 'TEAM'::text)"
            + " AND (workspace_id = current_owner_workspace()) AND (team_id = current_owner_team()))";

    private static final String WORK_PLACE_POLICY = "(((owner_kind)::text = 'WORK_PLACE'::text)"
            + " AND (workspace_id = current_owner_workspace()) AND (work_place_id = current_owner_work_place()))";

    private static final List<Policy> ACCOUNT_POLICIES = List.of(new Policy("*", OWNER_POLICY, OWNER_POLICY));

    /**
     * The mentor's rows that a person or a project team owns. A person's rows answer to the bound account and a team's
     * rows to the bound workspace and team, so another team of the workspace never passes. A member's erasure also
     * deletes the questions that the member asked the team.
     */
    private static final List<Policy> PERSON_OR_TEAM_POLICIES = List.of(
            new Policy("*", PERSONAL_POLICY, PERSONAL_POLICY),
            new Policy("*", TEAM_POLICY, TEAM_POLICY),
            new Policy("d", OWNER_POLICY, null));

    private static final Set<String> PERSON_OR_TEAM_TABLES = Set.of(
            "mentor_attempt",
            "mentor_attempt_basis",
            "mentor_attempt_basis_edge",
            "mentor_effect",
            "mentor_event",
            "mentor_request",
            "mentor_source");

    /**
     * A sealed review's event, request and attempts may also be a work place's (ADR 0160, amendment of 2026-12-08):
     * they answer to the bound workspace and work place, and no person's or team's binding shows them.
     */
    private static final List<Policy> PERSON_TEAM_OR_WORK_PLACE_POLICIES = List.of(
            new Policy("*", PERSONAL_POLICY, PERSONAL_POLICY),
            new Policy("*", TEAM_POLICY, TEAM_POLICY),
            new Policy("*", WORK_PLACE_POLICY, WORK_PLACE_POLICY),
            new Policy("d", OWNER_POLICY, null));

    private static final Set<String> WORK_PLACE_TABLES = Set.of("mentor_attempt", "mentor_event", "mentor_request");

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
                ? PERSON_TEAM_OR_WORK_PLACE_POLICIES
                : PERSON_OR_TEAM_TABLES.contains(table) ? PERSON_OR_TEAM_POLICIES : ACCOUNT_POLICIES;
        // A policy that is not the application role's permissive policy, or that a table without enabled and unforced
        // row-level security carries, never matches an expected one.
        assertThat(jdbc.query(
                        """
            SELECT CASE WHEN c.relrowsecurity AND NOT c.relforcerowsecurity AND p.polpermissive
                            AND p.polroles = ARRAY['hephaestus_app'::regrole::oid]
                        THEN p.polcmd::text ELSE 'unenforced' END AS command,
                   pg_get_expr(p.polqual, c.oid) AS qual, pg_get_expr(p.polwithcheck, c.oid) AS check_expression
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
