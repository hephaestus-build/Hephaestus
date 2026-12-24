package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** A team gets the organization that its own provider IDs prove, and none when they do not. */
@Tag("database")
class TeamOrganizationMigrationTest {
    private static final String CHANGELOG = "-refactor-team-organization.xml";
    private static final String CONTEXT = "prod";

    private static final int GITHUB = 9701;
    private static final int GITLAB = 9702;

    private static final int ACME = 9711;
    private static final int BETA = 9712;
    private static final int GAMMA = 9713;
    private static final int COURSE = 9721;
    private static final int INTRO = 9722;
    private static final int LAB = 9723;
    private static final int UNCONNECTED = 9724;

    private static final String ORGANIZATIONS =
            "SELECT concat_ws(' ', slug, organization_id) FROM team WHERE id BETWEEN 9751 AND 9799 ORDER BY id";

    private TestDatabase owner;

    @BeforeEach
    void teamsOfTheLastRelease() throws Exception {
        String name = "team_organization_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        execute("""
                INSERT INTO identity_provider (id, type, server_url) OVERRIDING SYSTEM VALUE VALUES
                    (%d, 'GITHUB', 'https://github.fill.test'), (%d, 'GITLAB', 'https://gitlab.fill.test')
                """.formatted(GITHUB, GITLAB));
        organization(ACME, GITHUB, 11, "acme");
        organization(BETA, GITHUB, 12, "beta");
        organization(GAMMA, GITHUB, 13, "gamma-now");
        organization(COURSE, GITLAB, 500, "course");
        organization(INTRO, GITLAB, 600, "course/intro");
        organization(LAB, GITLAB, 700, "lab-now");
        organization(UNCONNECTED, GITLAB, 800, "unconnected");
        for (int connected : new int[] {COURSE, INTRO, LAB}) workspace(connected);
        repository(9731, ACME, GITHUB);
        repository(9732, BETA, GITHUB);
        repository(9733, GAMMA, GITHUB);
        repository(9734, COURSE, GITLAB);
    }

    @Test
    void shouldFillAGitHubTeamOnlyWhenAProofAndTheStoredNameAgree() throws Exception {
        team(9751, GITHUB, "ACME", "permission", null);
        permission(9751, 9731);
        team(9752, GITHUB, "acme", "parent", 9751);
        team(9753, GITHUB, "acme", "review", null);
        requestedReview(9753, 9731);
        team(9754, GITHUB, "acme", "no-proof", null);
        team(9755, GITHUB, "acme", "proof-of-another", null);
        permission(9755, 9732);
        team(9756, GITHUB, "acme", "two-proofs", null);
        permission(9756, 9731);
        permission(9756, 9732);
        team(9757, GITHUB, "gamma-former", "renamed", null);
        permission(9757, 9733);
        // The repository moved to another organization after the last team sync.
        team(9758, GITHUB, "gamma-former", "renamed-and-moved", null);
        permission(9758, 9732);
        team(9759, GITHUB, "acme", "twice", null);
        permission(9759, 9731);
        team(9760, GITHUB, "ACME", "twice", null);
        permission(9760, 9731);
        execute("UPDATE team SET last_sync_at = now() - interval '1 day' WHERE id = 9759");
        team(9761, GITHUB, "acme", "loop-a", 9762);
        team(9762, GITHUB, "acme", "loop-b", 9761);

        upgrade();

        assertThat(PracticeMigrationFixture.column(owner, ORGANIZATIONS))
                .containsExactly(
                        "permission " + ACME,
                        "parent " + ACME,
                        "review " + ACME,
                        "no-proof",
                        "proof-of-another",
                        "two-proofs",
                        "renamed",
                        "renamed-and-moved",
                        "twice",
                        "twice " + ACME,
                        "loop-a",
                        "loop-b");
    }

    @Test
    void shouldFillAGitLabTeamByItsOwnParents() throws Exception {
        team(9751, GITLAB, "course", "root", null, 500);
        team(9752, GITLAB, "course", "child", 9751, 501);
        team(9753, GITLAB, "course", "inner-root-of-the-outer-group", 9751, 600);
        team(9754, GITLAB, "course/intro", "child-of-the-inner-group", 9753, 601);
        team(9755, GITLAB, "lab-former", "renamed-root", null, 700);
        team(9756, GITLAB, "lab-former", "renamed-child", 9755, 701);
        team(9757, GITLAB, "unconnected", "unconnected-root", null, 800);
        team(9758, GITLAB, "nobody", "two-groups-and-no-name", 9753, 900);
        team(9759, GITLAB, "course", "missing-parent", 99999, 901);
        team(9760, GITLAB, "course", "name-of-another", 9755, 902);
        // A project belongs to its direct subgroup, so its organization is not that of the connected group.
        team(9761, GITLAB, "course", "permission-only", null, 903);
        permission(9761, 9734);

        upgrade();

        assertThat(PracticeMigrationFixture.column(owner, ORGANIZATIONS))
                .containsExactly(
                        "root " + COURSE,
                        "child " + COURSE,
                        "inner-root-of-the-outer-group " + COURSE,
                        "child-of-the-inner-group " + INTRO,
                        "renamed-root " + LAB,
                        "renamed-child " + LAB,
                        "unconnected-root",
                        "two-groups-and-no-name",
                        "missing-parent",
                        "name-of-another",
                        "permission-only");
    }

    @Test
    void shouldStartTheThirtyDaysOfATeamWithoutAnOrganizationAtTheUpgrade() throws Exception {
        team(9751, GITHUB, "acme", "permission", null);
        permission(9751, 9731);
        team(9752, GITHUB, "acme", "no-proof", null);
        execute("UPDATE team SET last_sync_at = now() - interval '60 days'");

        upgrade();

        assertThat(PracticeMigrationFixture.column(owner, """
                        SELECT concat_ws(' ', slug, organization_missing_since > now() - interval '1 hour')
                        FROM team WHERE id BETWEEN 9751 AND 9799 ORDER BY id
                        """)).containsExactly("permission", "no-proof t");
        assertThatThrownBy(() -> execute("UPDATE team SET organization_missing_since = NULL WHERE id = 9752"))
                .hasMessageContaining("ck_team_organization_or_missing_since");
        execute("DELETE FROM team_repository_permission WHERE team_id = 9751");
        execute("UPDATE repository SET organization_id = NULL WHERE organization_id = " + ACME);
        execute("DELETE FROM organization WHERE id = " + ACME);
        assertThat(PracticeMigrationFixture.column(owner, ORGANIZATIONS)).containsExactly("no-proof");
    }

    @Test
    void shouldStopARollbackBecauseTheOldNamesAreGone() throws Exception {
        team(9751, GITLAB, "lab-former", "renamed-root", null, 700);
        team(9752, GITLAB, "course", "missing-parent", 99999, 901);
        upgrade();

        liquibase(liquibase -> {
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .hasStackTraceContaining("restore the database backup from before the upgrade");
            liquibase.getDatabase().rollback();
        });

        assertThat(PracticeMigrationFixture.column(owner, ORGANIZATIONS))
                .containsExactly("renamed-root " + LAB, "missing-parent");
    }

    private void organization(int id, int provider, int nativeId, String login) {
        execute("""
                INSERT INTO organization (id, native_id, provider_id, login)
                OVERRIDING SYSTEM VALUE VALUES (%d, %d, %d, '%s')
                """.formatted(id, nativeId, provider, login));
    }

    private void workspace(int organization) {
        execute("""
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status, organization_id)
                OVERRIDING SYSTEM VALUE VALUES (%1$d, 'fill-%1$d', 'Fill', 'fill-%1$d', 'ORG', 'ACTIVE', %1$d)
                """.formatted(organization));
    }

    private void repository(int id, int organization, int provider) {
        execute("""
                INSERT INTO repository (id, native_id, provider_id, organization_id, name, name_with_owner,
                    is_archived, is_disabled, is_private)
                OVERRIDING SYSTEM VALUE
                VALUES (%1$d, %1$d, %3$d, %2$d, 'repo-%1$d', 'fill/repo-%1$d', false, false, false)
                """.formatted(id, organization, provider));
    }

    private void team(int id, int provider, String organization, String slug, @Nullable Integer parent) {
        team(id, provider, organization, slug, parent, id);
    }

    private void team(int id, int provider, String organization, String slug, @Nullable Integer parent, int nativeId) {
        execute("""
                INSERT INTO team (id, native_id, provider_id, organization, slug, parent_id, last_sync_at)
                OVERRIDING SYSTEM VALUE VALUES (%d, %d, %d, '%s', '%s', %s, now())
                """.formatted(id, nativeId, provider, organization, slug, parent));
    }

    private void permission(int team, int repository) {
        execute("INSERT INTO team_repository_permission (team_id, repository_id, permission) VALUES (%d, %d, 'READ')"
                .formatted(team, repository));
    }

    private void requestedReview(int team, int repository) {
        execute("""
                INSERT INTO issue (issue_type, id, native_id, provider_id, repository_id, number, comments_count, is_locked)
                OVERRIDING SYSTEM VALUE VALUES ('PULL_REQUEST', 9741, 9741, %d, %d, 1, 0, false)
                """.formatted(GITHUB, repository));
        execute("INSERT INTO pull_request_requested_team (pull_request_id, team_id) VALUES (9741, %d)".formatted(team));
    }

    private void execute(String sql) {
        PracticeMigrationFixture.execute(owner, sql);
    }

    private void upgrade() throws Exception {
        liquibase(liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
    }

    private interface LiquibaseStep {
        void run(Liquibase liquibase) throws Exception;
    }

    private void liquibase(LiquibaseStep step) throws Exception {
        var source = new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password());
        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            step.run(liquibase);
        }
    }
}
