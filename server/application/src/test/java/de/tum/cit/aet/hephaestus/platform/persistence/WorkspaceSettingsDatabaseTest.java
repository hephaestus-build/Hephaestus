package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class WorkspaceSettingsDatabaseTest {
    @Test
    void shouldAnswerTheStoredModeOfOneWorkspaceWhateverElseIsBound() throws Exception {
        var owner = settings();

        for (String binding : List.of(
                "",
                "-c%20hephaestus.owner_account=979701",
                "-c%20hephaestus.owner_workspace=979712"
                        + "%20-c%20hephaestus.owner_team=5b0c2a52-5f0b-4a35-9d5c-1f2d3e4f5a6b",
                "-c%20hephaestus.owner_workspace=979712")) {
            assertThat(PracticeDatabase.column(bound(owner, binding), defaultsOf(979712)))
                    .as("bound with '%s'", binding)
                    .containsExactly("unset t");
        }
        var unbound = bound(owner, "");
        assertThat(PracticeDatabase.column(unbound, defaultsOf(979713))).containsExactly("OFF f");
        assertThat(PracticeDatabase.column(unbound, defaultsOf(979799)))
                .as("a workspace that is gone")
                .isEmpty();
        assertThatThrownBy(() -> PracticeDatabase.column(unbound, defaultsOf(979714)))
                .hasStackTraceContaining("workspace 979714 has no practice settings");
        assertThatThrownBy(() -> PracticeDatabase.column(
                        bound(owner, "-c%20hephaestus.owner_workspace=979712"), defaultsOf(979713)))
                .hasStackTraceContaining("another workspace is bound");
    }

    private static String defaultsOf(long workspaceId) {
        return "SELECT concat_ws(' ', coalesce(stored_mode, 'unset'), stored_work_copy)"
                + " FROM workspace_feedback_defaults(" + workspaceId + ")";
    }

    /** The application role with the options that bind its session. */
    private static TestDatabase bound(TestDatabase owner, String options) {
        var application = PostgreSQLTestContainer.asApplication(owner);
        return new TestDatabase(
                application.jdbcUrl() + (options.isEmpty() ? "" : "%20" + options),
                application.username(),
                application.password());
    }

    @Test
    void shouldReturnTheScopeUnderTheCurrentOwner() throws Exception {
        var owner = settings();

        for (String binding : List.of(
                "",
                "-c%20hephaestus.owner_account=979901",
                "-c%20hephaestus.owner_workspace=979913"
                        + "%20-c%20hephaestus.owner_team=5b0c2a52-5f0b-4a35-9d5c-1f2d3e4f5a6b",
                "-c%20hephaestus.owner_workspace=979913")) {
            assertThat(PracticeDatabase.column(bound(owner, binding), scopeOf(979913)))
                    .as("bound with '%s'", binding)
                    .containsExactly("ALL SELECTED");
        }
        var unbound = bound(owner, "");
        assertThat(PracticeDatabase.column(unbound, scopeOf(979912))).containsExactly("SELECTED ALL");
        assertThat(PracticeDatabase.column(unbound, scopeOf(979999)))
                .as("a workspace that is gone")
                .isEmpty();
        assertThatThrownBy(() -> PracticeDatabase.column(unbound, scopeOf(979914)))
                .hasStackTraceContaining("workspace 979914 has no review settings");
        assertThatThrownBy(() -> PracticeDatabase.column(
                        bound(owner, "-c%20hephaestus.owner_workspace=979913"), scopeOf(979912)))
                .hasStackTraceContaining("another workspace is bound");
    }

    private static String scopeOf(long workspaceId) {
        return "SELECT concat_ws(' ', repositories, people) FROM workspace_review_scope(" + workspaceId + ")";
    }

    @Test
    void shouldAnswerTheSwitchesOfOneWorkspaceWhateverElseIsBound() throws Exception {
        var owner = settings();

        for (String binding : List.of(
                "",
                "-c%20hephaestus.owner_account=979901",
                "-c%20hephaestus.owner_workspace=979913"
                        + "%20-c%20hephaestus.owner_team=5b0c2a52-5f0b-4a35-9d5c-1f2d3e4f5a6b",
                "-c%20hephaestus.owner_workspace=979913")) {
            assertThat(PracticeDatabase.column(bound(owner, binding), switchesOf(979913)))
                    .as("bound with '%s'", binding)
                    .containsExactly("f t 1 0");
        }
        var unbound = bound(owner, "");
        assertThat(PracticeDatabase.column(unbound, switchesOf(979912))).containsExactly("t t 3 0");
        assertThat(PracticeDatabase.column(unbound, switchesOf(979999)))
                .as("a workspace that is gone")
                .isEmpty();
        assertThat(PracticeDatabase.column(unbound, switchesOf(979914)))
                .as("a workspace whose switches nobody changed")
                .containsExactly("t t 0 0");
        assertThatThrownBy(() -> PracticeDatabase.column(
                        bound(owner, "-c%20hephaestus.owner_workspace=979913"), switchesOf(979912)))
                .hasStackTraceContaining("another workspace is bound");
    }

    private static String switchesOf(long workspaceId) {
        return "SELECT concat_ws(' ', workspace_shared, workspace_private, shared_off_count, private_off_count)"
                + " FROM mentoring_switches(" + workspaceId + ", NULL)";
    }

    @Test
    void shouldHideOtherOrganizationsSettingsEvenWhenNoWorkspaceIsBound() {
        var other = NativeOrganization.otherApplication(settings());
        for (String query : List.of(defaultsOf(979712), scopeOf(979913), switchesOf(979912), defaultsOf(979714))) {
            assertThat(PracticeDatabase.column(other, query)).as(query).isEmpty();
        }
    }

    private static TestDatabase settings() {
        var name = "settings_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var migrated = PostgreSQLTestContainer.asOwner(database);
        PostgreSQLTestContainer.migrateDatabase(migrated, "prod");
        NativeOrganization.seed(migrated);
        NativeOrganization.workspaces(migrated, 979712, 979713, 979714, 979912, 979913, 979914);
        var owner = NativeOrganization.bind(migrated);
        PracticeDatabase.execute(owner, """
                INSERT INTO practice_settings(workspace_id,version,default_feedback_mode,work_copy_enabled)
                VALUES (979712,0,NULL,true),(979713,0,'OFF',false);
                INSERT INTO mentoring_settings(workspace_id,shared_enabled,shared_off_count)
                VALUES (979912,true,3),(979913,false,1);
                INSERT INTO review_settings(workspace_id,version,review_scope_repositories,review_scope_people)
                VALUES (979912,0,'SELECTED','ALL'),(979913,0,'ALL','SELECTED');
                """);
        return owner;
    }
}
