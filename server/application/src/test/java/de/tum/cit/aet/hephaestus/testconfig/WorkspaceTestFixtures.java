package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceStatusFixture;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.util.ReflectionTestUtils;

/** Shared test fixtures for workspace + matching Connection rows. */
public final class WorkspaceTestFixtures {

    private WorkspaceTestFixtures() {}

    /** A direct save skips the event that gives a new workspace its three settings rows. */
    public static Workspace saveWithSettings(WorkspaceRepository workspaces, JdbcTemplate jdbc, Workspace workspace) {
        var saved = workspaces.saveAndFlush(workspace);
        insertSettings(jdbc, saved.getId());
        return saved;
    }

    public static void insertSettings(JdbcTemplate jdbc, long workspaceId) {
        PracticeSettingsFixtures.row(jdbc, workspaceId);
        FeedbackSettingsFixtures.row(jdbc, workspaceId);
        ReviewSettingsFixtures.row(jdbc, workspaceId);
    }

    /** Unsaved active workspace with conventional defaults, both budgets chosen as no limit. */
    public static Workspace activeWorkspace(String slug) {
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug(slug);
        workspace.setDisplayName("Workspace " + slug);
        workspace.setAccountLogin(slug + "-org");
        workspace.setAccountType(AccountType.ORG);
        workspace.setPublicActivityEnabled(true);
        workspace.resume();
        return withBudgetsChosen(workspace);
    }

    /**
     * Chooses no limit for each budget of {@code workspace} that nobody chose, as an admin of a running deployment
     * has. A budget that nobody chose refuses paid model calls, so a test that makes them starts from here. A test of
     * the unchosen state creates its workspace without this.
     */
    public static Workspace withBudgetsChosen(Workspace workspace) {
        if (workspace.getMonthlyLlmBudgetUsd() == null && workspace.getMonthlyLlmBudgetUnlimitedOrigin() == null)
            workspace.chooseInstanceLlmBudget(null);
        if (workspace.getMonthlyByoLlmBudgetUsd() == null && workspace.getMonthlyByoLlmBudgetUnlimitedOrigin() == null)
            workspace.chooseOwnProviderLlmBudget(null);
        return workspace;
    }

    /**
     * Creates an unsaved GitHub App installation workspace with standard defaults.
     * Provider classification is supplied by the matching Connection row — call
     * {@link #persistInstallationWorkspace} to persist both atomically.
     */
    public static WorkspaceBuilder installationWorkspace(long installationId, String login) {
        return new WorkspaceBuilder(installationId, login);
    }

    /**
     * Persist a GitHub App installation workspace AND its backing {@code Connection} row.
     *
     * <p>Returns the saved Workspace; the matching ACTIVE GitHub Connection is keyed
     * by {@code installationId} and discoverable via {@code ConnectionRepository.findByWorkspaceIdAndKind}.
     */
    public static Workspace persistInstallationWorkspace(
            WorkspaceRepository workspaceRepository,
            ConnectionRepository connectionRepository,
            WorkspaceBuilder builder,
            long installationId) {
        Workspace saved = workspaceRepository.save(builder.build());
        connectGitHubApp(connectionRepository, saved, installationId);
        return saved;
    }

    /** Gives {@code workspace} an active connection to the GitHub App installation {@code installationId}. */
    public static void connectGitHubApp(
            ConnectionRepository connectionRepository, Workspace workspace, long installationId) {
        GitHubAppConfig cfg = new GitHubAppConfig(installationId, /* serverUrl */ null);
        Connection connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, cfg);
        connection.setDisplayName(workspace.getAccountLogin());
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connectionRepository.save(connection);
    }

    /**
     * Persist a GitLab PAT workspace AND its backing {@code Connection} row. PAT
     * itself is NOT persisted on the Connection (skipped in unit-test fixtures); use
     * {@code ReplaceToken.replace} in tests that need a real token blob.
     */
    public static Workspace persistGitLabWorkspace(
            WorkspaceRepository workspaceRepository,
            ConnectionRepository connectionRepository,
            GitLabWorkspaceBuilder builder,
            String serverUrl) {
        Workspace saved = workspaceRepository.save(builder.build());
        connectGitLab(connectionRepository, saved, serverUrl);
        return saved;
    }

    /** Gives {@code workspace} an active GitLab connection to {@code serverUrl}. */
    public static void connectGitLab(ConnectionRepository connectionRepository, Workspace workspace, String serverUrl) {
        GitLabConfig cfg = new GitLabConfig(serverUrl, 42L, null);
        Connection connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, cfg);

        connection.setDisplayName(workspace.getAccountLogin());
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connectionRepository.save(connection);
    }

    /**
     * Records a complete collaborator listing of every repository the workspace monitors, except {@code restricted},
     * that names each current member with a role that reads code: Reporter on GitLab, read on GitHub. Member Activity
     * reads only the repositories that every member may read (ADR 0125 decision 11). A member without an identity on a
     * repository's provider gets no row, as at the provider. The test owns the rows and listing time of
     * {@code restricted}.
     */
    public static void everyMemberReads(JdbcTemplate jdbc, long workspaceId, Collection<Long> restricted) {
        String excluded = restricted.stream().map(String::valueOf).collect(Collectors.joining(",", "{", "}"));
        jdbc.update("""
                INSERT INTO repository_collaborator (repository_id, user_id, permission)
                SELECT DISTINCT r.id, u.id, CASE p.type WHEN 'GITLAB' THEN 'TRIAGE' ELSE 'READ' END
                FROM repository_to_monitor m
                JOIN repository r ON r.name_with_owner = m.name_with_owner AND r.native_id = m.native_id
                JOIN identity_provider p ON p.id = r.provider_id
                JOIN membership reader ON reader.workspace_id = m.workspace_id AND reader.left_at IS NULL
                JOIN identity i ON i.account_id = reader.account_id AND i.provider_team_id = '' AND i.disabled_at IS NULL
                    AND i.provider_id = r.provider_id
                JOIN "user" u ON u.provider_id = i.provider_id AND CAST(u.native_id AS text) = i.provider_user_key
                WHERE m.workspace_id = ? AND NOT (r.id = ANY (CAST(? AS bigint[])))
                ON CONFLICT DO NOTHING
                """, workspaceId, excluded);
        jdbc.update("""
                UPDATE repository r SET readers_listed_at = statement_timestamp()
                FROM repository_to_monitor m
                WHERE m.workspace_id = ? AND r.name_with_owner = m.name_with_owner AND r.native_id = m.native_id
                  AND NOT (r.id = ANY (CAST(? AS bigint[])))
                """, workspaceId, excluded);
        listReaders(jdbc, jdbc.query("""
                        SELECT r.id FROM repository_to_monitor m
                        JOIN repository r ON r.name_with_owner = m.name_with_owner AND r.native_id = m.native_id
                        WHERE m.workspace_id = ? AND NOT (r.id = ANY (CAST(? AS bigint[])))
                        """, (row, index) -> row.getLong(1), workspaceId, excluded), Duration.ZERO);
    }

    /**
     * Records a complete collaborator listing of one repository, as a sync stores it for every monitor: it ended {@code age} ago, it
     * replaced every stored collaborator, and it named exactly {@code roles}, by mirrored user id.
     */
    public static void completeListing(
            JdbcTemplate jdbc, long repositoryId, Duration age, Map<Long, RepositoryCollaborator.Permission> roles) {
        jdbc.update("DELETE FROM repository_collaborator WHERE repository_id = ?", repositoryId);
        roles.forEach((user, role) -> jdbc.update(
                "INSERT INTO repository_collaborator (repository_id, user_id, permission) VALUES (?, ?, ?)",
                repositoryId,
                user,
                role.name()));
        jdbc.update(
                "UPDATE repository SET readers_listed_at = statement_timestamp() - make_interval(secs => ?) WHERE id = ?",
                (double) age.toSeconds(),
                repositoryId);
        listReaders(jdbc, List.of(repositoryId), age);
    }

    /**
     * The listing of one repository stopped before its end: the stored collaborators stay and prove nothing, and the
     * monitors drop their readers and wait.
     */
    public static void stoppedListing(JdbcTemplate jdbc, long repositoryId) {
        jdbc.update("UPDATE repository SET readers_listed_at = NULL WHERE id = ?", repositoryId);
        jdbc.update("""
                UPDATE repository_to_monitor m SET visibility_class = 'RESTRICTED', proof_state = 'PENDING',
                    proof_reason = 'LISTING_INCOMPLETE'
                FROM repository r WHERE r.id = ? AND r.native_id = m.native_id
                """, repositoryId);
    }

    /**
     * Records for every monitor of these private repositories that the provider listed, {@code age} ago, each stored
     * collaborator with a role that reads the work. {@code resource_reader} is under row security and these rows may be
     * part of the test's open transaction, so the same connection binds each workspace and restores the one before.
     */
    public static void listReaders(JdbcTemplate jdbc, Collection<Long> repositoryIds, Duration age) {
        for (Long repositoryId : repositoryIds) {
            for (Map<String, Object> monitor : jdbc.queryForList("""
                    SELECT m.id, m.workspace_id FROM repository_to_monitor m
                    JOIN repository r ON r.native_id = m.native_id AND r.name_with_owner = m.name_with_owner
                    WHERE r.id = ? AND r.visibility = 'PRIVATE'
                    """, repositoryId)) {
                jdbc.update("""
                        UPDATE repository_to_monitor SET visibility_class = 'RESTRICTED', proof_state = 'PROVEN',
                            proof_reason = 'READERS_LISTED',
                            readers_synced_at = statement_timestamp() - make_interval(secs => ?)
                        WHERE id = ?
                        """, (double) age.toSeconds(), monitor.get("id"));
                inWorkspace(jdbc, Objects.requireNonNull(monitor.get("workspace_id")), bound -> {
                    bound.update("DELETE FROM resource_reader WHERE repository_to_monitor_id = ?", monitor.get("id"));
                    bound.update("""
                            INSERT INTO resource_reader
                                (workspace_id, repository_to_monitor_id, provider_id, reader_native_id)
                            SELECT ?, ?, u.provider_id, u.native_id
                            FROM repository_collaborator c
                            JOIN "user" u ON u.id = c.user_id
                            JOIN identity_provider p ON p.id = u.provider_id
                            WHERE c.repository_id = ? AND (c.permission IN ('TRIAGE', 'WRITE', 'MAINTAIN', 'ADMIN')
                                OR (p.type = 'GITHUB' AND c.permission = 'READ'))
                            """, monitor.get("workspace_id"), monitor.get("id"), repositoryId);
                });
            }
        }
    }

    /** Runs {@code write} on one connection that carries the account rules of the workspace. */
    public static void inWorkspace(JdbcTemplate jdbc, Object workspaceId, Consumer<JdbcTemplate> write) {
        jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            var bound = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            String before = bound.queryForObject(
                    "SELECT COALESCE(current_setting('hephaestus.owner_workspace', true), '')", String.class);
            bound.queryForObject(
                    "SELECT set_config('hephaestus.owner_workspace', ?, false)", String.class, workspaceId.toString());
            write.accept(bound);
            bound.queryForObject("SELECT set_config('hephaestus.owner_workspace', ?, false)", String.class, before);
            return true;
        });
    }

    /**
     * Creates an unsaved repository monitor.
     */
    public static RepositoryToMonitor repositoryMonitor(Workspace workspace, String nameWithOwner, long nativeId) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setWorkspace(workspace);
        monitor.setNameWithOwner(nameWithOwner);
        monitor.setNativeId(nativeId);
        return monitor;
    }

    /**
     * Creates an unsaved GitLab PAT workspace with standard defaults. Provider
     * classification is supplied by the matching Connection row — call
     * {@link #persistGitLabWorkspace} to persist both atomically.
     */
    public static GitLabWorkspaceBuilder gitLabPatWorkspace(String groupPath) {
        return new GitLabWorkspaceBuilder(groupPath);
    }

    /**
     * Fluent builder for GitHub App installation test workspaces.
     */
    public static class WorkspaceBuilder {

        private final Workspace workspace;

        private WorkspaceBuilder(long installationId, String login) {
            workspace = new Workspace();
            workspace.setWorkspaceSlug("ws-install-" + installationId);
            workspace.setDisplayName("Workspace " + installationId);
            workspace.setAccountLogin(login);
            workspace.setAccountType(AccountType.ORG);
            workspace.setPublicActivityEnabled(false);
        }

        public WorkspaceBuilder withStatus(Workspace.WorkspaceStatus status) {
            WorkspaceStatusFixture.withStatus(workspace, status);
            return this;
        }

        public WorkspaceBuilder withAccountType(AccountType type) {
            workspace.setAccountType(type);
            return this;
        }

        public WorkspaceBuilder withRepositorySelection(RepositorySelection selection) {
            workspace.setRepositorySelection(selection);
            return this;
        }

        public WorkspaceBuilder withSlug(String slug) {
            workspace.setWorkspaceSlug(slug);
            return this;
        }

        public Workspace build() {
            return withBudgetsChosen(workspace);
        }
    }

    /**
     * Fluent builder for GitLab PAT test workspaces.
     */
    public static class GitLabWorkspaceBuilder {

        private final Workspace workspace;

        private GitLabWorkspaceBuilder(String groupPath) {
            workspace = new Workspace();
            workspace.setWorkspaceSlug("ws-gitlab-" + groupPath.replace("/", "-"));
            workspace.setDisplayName("GitLab " + groupPath);
            workspace.setAccountLogin(groupPath);
            workspace.setAccountType(AccountType.ORG);
            workspace.setPublicActivityEnabled(false);
        }

        public GitLabWorkspaceBuilder withSlug(String slug) {
            workspace.setWorkspaceSlug(slug);
            return this;
        }

        public GitLabWorkspaceBuilder withStatus(Workspace.WorkspaceStatus status) {
            WorkspaceStatusFixture.withStatus(workspace, status);
            return this;
        }

        public Workspace build() {
            return withBudgetsChosen(workspace);
        }
    }
}
