package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.mentoring.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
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
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Shared test fixtures for workspace + matching Connection rows. */
public final class WorkspaceTestFixtures {

    private WorkspaceTestFixtures() {}

    /** A direct save skips the event that gives a new workspace its three settings rows and its two budgets. */
    public static Workspace saveWithSettings(WorkspaceRepository workspaces, JdbcTemplate jdbc, Workspace workspace) {
        var saved = workspaces.saveAndFlush(workspace);
        insertSettings(jdbc, saved.getId());
        chooseTestBudgets(jdbc, saved.getId());
        return saved;
    }

    public static void insertSettings(JdbcTemplate jdbc, long workspaceId) {
        PracticeSettingsFixtures.row(jdbc, workspaceId);
        FeedbackSettingsFixtures.row(jdbc, workspaceId);
        ReviewSettingsFixtures.row(jdbc, workspaceId);
    }

    /** Unsaved active workspace with conventional defaults. */
    public static Workspace activeWorkspace(String slug) {
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug(slug);
        workspace.setDisplayName("Workspace " + slug);
        workspace.setAccountLogin(slug + "-org");
        workspace.setAccountType(AccountType.ORG);
        workspace.resume();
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
        var login = workspace.getAccountLogin();
        var accountType = workspace.getAccountType();
        if (accountType != null && login != null && !login.isBlank()) {
            ConnectionFixtures.confirmRoot(connection, new Connection.Root(installationId, accountType, login, null));
        }
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        long connectionId = connectionRepository.save(connection).getId();
        if (workspace.getAccountType() == AccountType.ORG) {
            workspace.setMembershipConnectionId(connectionId);
            workspace.letMembersJoinFrom(connectionId, true);
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                designate(workspace, connectionId);
            }
        }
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
        return persistGitLabWorkspace(workspaceRepository, connectionRepository, builder, serverUrl, 42L);
    }

    public static Workspace persistGitLabWorkspace(
            WorkspaceRepository workspaceRepository,
            ConnectionRepository connectionRepository,
            GitLabWorkspaceBuilder builder,
            String serverUrl,
            long groupId) {
        Workspace saved = workspaceRepository.save(builder.build());
        connectGitLab(connectionRepository, saved, serverUrl, groupId);
        return saved;
    }

    /** The fixture's account login supplies the GitLab group path. A missing login leaves the root unbound. */
    public static void connectGitLab(ConnectionRepository connectionRepository, Workspace workspace, String serverUrl) {
        connectGitLab(connectionRepository, workspace, serverUrl, 42L);
    }

    public static void connectGitLab(
            ConnectionRepository connectionRepository, Workspace workspace, String serverUrl, long groupId) {
        GitLabConfig cfg = new GitLabConfig(serverUrl, groupId, null);
        Connection connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, cfg);
        String groupPath = workspace.getAccountLogin();
        if (groupPath != null)
            ConnectionFixtures.confirmRoot(
                    connection, new Connection.Root(cfg.connectedGroupId(), AccountType.ORG, groupPath, null));

        connection.setDisplayName(groupPath);
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        long connectionId = connectionRepository.save(connection).getId();
        if (workspace.getAccountType() == AccountType.ORG) {
            workspace.setMembershipConnectionId(connectionId);
            workspace.letMembersJoinFrom(connectionId, true);
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                designate(workspace, connectionId);
            }
        }
    }

    /**
     * Records a complete collaborator listing of every repository the workspace monitors, except {@code restricted},
     * that names each current member with a role that reads code: Reporter on GitLab, read on GitHub. Member Activity
     * reads only the repositories that every member may read (ADR 0093 decision 1). A member without an identity on a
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

    /** A project whose latest sync observed all three GitLab features enabled. */
    public static void enabledGitLabFeatures(JdbcTemplate jdbc, long repositoryId) {
        jdbc.update("""
                UPDATE repository SET issues_access = 'ENABLED', merge_requests_access = 'ENABLED',
                    repository_access = 'ENABLED', feature_access_read_at = statement_timestamp() WHERE id = ?
                """, repositoryId);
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
     * The part of an {@code UPDATE repository_to_monitor SET} that gives a proof the access that the workspace has now.
     * Without it, the proof that the statement writes does not count.
     */
    public static final String WITH_CURRENT_ACCESS = """
            (proof_connection_id, proof_access_generation) = (
                SELECT source.connection_id, source.repository_access_generation FROM workspace_source_provider source
                WHERE source.workspace_id = repository_to_monitor.workspace_id AND source.connection_id=repository_to_monitor.connection_id)\
            """;

    /**
     * The listing of one repository stopped before its end: the stored collaborators stay and prove nothing, and the
     * monitors drop their readers and wait.
     */
    public static void stoppedListing(JdbcTemplate jdbc, long repositoryId) {
        jdbc.update("UPDATE repository SET readers_listed_at = NULL WHERE id = ?", repositoryId);
        jdbc.update("""
                UPDATE repository_to_monitor SET visibility_class = 'RESTRICTED', proof_state = 'PENDING',
                    proof_reason = 'LISTING_INCOMPLETE', %s
                WHERE native_id = (SELECT native_id FROM repository WHERE id = ?)
                """.formatted(WITH_CURRENT_ACCESS), repositoryId);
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
                            readers_synced_at = statement_timestamp() - make_interval(secs => ?), %s
                        WHERE id = ?
                        """.formatted(WITH_CURRENT_ACCESS), (double) age.toSeconds(), monitor.get("id"));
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

    /** A test that pays for a call needs a choice. Keep any limit that creation already set. */
    public static void chooseTestBudgets(JdbcTemplate jdbc, long workspaceId) {
        WorkspaceTestFixtures.inWorkspace(jdbc, workspaceId, bound -> bound.update("""
                INSERT INTO llm_budget(id, workspace_id, purse, origin, version)
                VALUES (gen_random_uuid(), ?, 'INSTANCE', 'ADMIN', 0), (gen_random_uuid(), ?, 'WORKSPACE', 'ADMIN', 0)
                ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO UPDATE SET origin = 'ADMIN'
                WHERE llm_budget.monthly_usd IS NULL AND llm_budget.origin IS NULL
                """, workspaceId, workspaceId));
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

    private static void designate(Workspace workspace, long connectionId) {
        workspace.setMembershipConnectionId(connectionId);
        workspace.letMembersJoinFrom(connectionId, true);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE workspace SET membership_connection_id=?, member_connection_ids=ARRAY[?::bigint] WHERE id=?",
                        connectionId,
                        connectionId,
                        workspace.getId());
    }

    /** Retained monitors in a fixture that exercises no live connection still need an owner. */
    public static long retainedSource(long workspaceId) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc().queryForObject("""
                INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,config,server_url,origin)
                VALUES (?,'GITHUB',gen_random_uuid()::text,'DISCONNECTED','{"mode":"GITHUB_PAT"}',
                        'https://github.com','https://github.com') RETURNING id
                """, Long.class, workspaceId));
    }

    /** Links an organization of GitHub. Seeds the exclusive link after its workspace and source have committed. */
    public static void linkOrganization(Workspace workspace, long organizationId) {
        var jdbc = PostgreSQLTestContainer.ownerJdbc();
        var sources = jdbc.queryForList("""
                SELECT id FROM connection WHERE workspace_id=? AND kind IN ('GITHUB','GITLAB')
                ORDER BY state='ACTIVE' DESC,id DESC
                """, Long.class, workspace.getId());
        long connectionId = sources.isEmpty() ? retainedSource(workspace.getId()) : sources.getFirst();
        designate(workspace, connectionId);
        jdbc.update("""
                INSERT INTO github.workspace_organization AS stored(workspace_id,connection_id,organization_id) VALUES (?,?,?)
                ON CONFLICT(workspace_id,connection_id) DO UPDATE SET organization_id=excluded.organization_id
                """, workspace.getId(), connectionId, organizationId);
    }

    public static @Nullable Long organizationOf(Workspace workspace) {
        return PostgreSQLTestContainer.ownerJdbc().queryForObject("""
                SELECT s.organization_id FROM workspace w LEFT JOIN github.workspace_organization s
                  ON s.workspace_id=w.id AND s.connection_id=w.membership_connection_id WHERE w.id=?
                """, Long.class, workspace.getId());
    }

    /** As {@link #linkOrganization}, for the GitLab group that the workspace holds. */
    public static void linkGroup(Workspace workspace, long groupId) {
        long connectionId = sourceId(workspace.getId());
        designate(workspace, connectionId);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO gitlab.workspace_group (workspace_id, connection_id, group_id) VALUES (?,?,?)",
                        workspace.getId(),
                        connectionId,
                        groupId);
    }

    /** The GitLab group that the workspace holds through the connection whose people join it. */
    public static @Nullable Long groupOf(Workspace workspace) {
        return PostgreSQLTestContainer.ownerJdbc().queryForObject("""
                SELECT s.group_id FROM workspace w LEFT JOIN gitlab.workspace_group s
                  ON s.workspace_id=w.id AND s.connection_id=w.membership_connection_id WHERE w.id=?
                """, Long.class, workspace.getId());
    }

    /** Reuse the transaction that saved a fixture. A separate owner connection cannot see an uncommitted grant. */
    private static JdbcTemplate monitorJdbc() {
        for (var resource : TransactionSynchronizationManager.getResourceMap().values()) {
            if (resource instanceof ConnectionHolder holder) {
                return new JdbcTemplate(new SingleConnectionDataSource(holder.getConnection(), true));
            }
        }
        return PostgreSQLTestContainer.ownerJdbc();
    }

    /** The source of a test workspace. Fixtures with several sources pass the ID explicitly. */
    public static long sourceId(long workspaceId) {
        return Objects.requireNonNull(monitorJdbc().queryForObject("""
                SELECT id FROM connection WHERE workspace_id=? AND kind IN ('GITHUB','GITLAB')
                ORDER BY state='ACTIVE' DESC, id DESC LIMIT 1
                """, Long.class, workspaceId));
    }

    /** The host that this connection reads from. */
    public static long providerOf(long workspaceId, long connectionId) {
        var jdbc = monitorJdbc();
        // Fixtures that save a connection directly skip the namespace registration at activation.
        jdbc.update("""
                INSERT INTO identity_provider(type,server_url)
                SELECT kind,server_url FROM connection WHERE id=? AND workspace_id=?
                ON CONFLICT (type,server_url) DO NOTHING
                """, connectionId, workspaceId);
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT p.id FROM connection c JOIN identity_provider p ON p.type=c.kind AND p.server_url=c.server_url
                WHERE c.id=? AND c.workspace_id=?
                """, Long.class, connectionId, workspaceId));
    }

    /** Binds both parts of a source, including for monitors that outlive a disconnect. */
    public static void bindMonitor(RepositoryToMonitor monitor, long connectionId) {
        monitor.setConnectionId(connectionId);
        monitor.setProviderId(providerOf(monitor.getWorkspaceId(), connectionId));
    }

    /** The connection that the workspace reads its members from, or its only one. */
    public static long connectionOf(Workspace workspace) {
        return workspace.getMembershipConnectionId() == null
                ? sourceId(workspace.getId())
                : workspace.getMembershipConnectionId();
    }

    /** Stores which repositories a committed workspace follows. */
    public static void selectRepositories(Workspace workspace, RepositorySelection selection) {
        PostgreSQLTestContainer.ownerJdbc()
                .update("""
                INSERT INTO workspace_sync_state (workspace_id, connection_id, repository_selection) VALUES (?, ?, ?)
                ON CONFLICT (workspace_id,connection_id) DO UPDATE SET repository_selection = EXCLUDED.repository_selection
                """, workspace.getId(), sourceId(workspace.getId()), selection.name());
    }

    /** The committed selection of the workspace, or null if it stored none. */
    public static @Nullable RepositorySelection selectionOf(long workspaceId) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT repository_selection FROM workspace_sync_state"
                                + " WHERE workspace_id = ? AND repository_selection IS NOT NULL",
                        RepositorySelection.class,
                        workspaceId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    /**
     * Creates an unsaved repository monitor.
     */
    public static RepositoryToMonitor repositoryMonitor(Workspace workspace, String nameWithOwner, long nativeId) {
        return repositoryMonitor(workspace, connectionOf(workspace), nameWithOwner, nativeId);
    }

    public static RepositoryToMonitor repositoryMonitor(
            Workspace workspace, long connectionId, String nameWithOwner, long nativeId) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setWorkspaceId(workspace.getId());
        bindMonitor(monitor, connectionId);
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
        }

        public WorkspaceBuilder withStatus(Workspace.WorkspaceStatus status) {
            WorkspaceStatusFixture.withStatus(workspace, status);
            return this;
        }

        public WorkspaceBuilder withAccountType(AccountType type) {
            workspace.setAccountType(type);
            return this;
        }

        public WorkspaceBuilder withSlug(String slug) {
            workspace.setWorkspaceSlug(slug);
            return this;
        }

        public Workspace build() {
            return workspace;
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
            return workspace;
        }
    }

    /** The tool that an item of this kind names in a test, or null for a kind that needs none, such as a submission. */
    public static @Nullable String toolOf(String kind) {
        if (kind.startsWith("scm.")) return "GITHUB";
        return kind.equals("docs.document") ? "OUTLINE" : null;
    }
}
