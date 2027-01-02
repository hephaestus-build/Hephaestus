package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceStatusFixture;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Shared test fixtures for workspace + matching Connection rows. */
public final class WorkspaceTestFixtures {

    private WorkspaceTestFixtures() {}

    /** A direct save skips the event that gives a new workspace its settings row and its two budgets. */
    public static Workspace saveWithSettings(WorkspaceRepository workspaces, FixtureSql fixture, Workspace workspace) {
        return fixture.read(jdbc -> saveWithSettingsInTransaction(workspaces, jdbc, workspace));
    }

    public static Workspace saveWithSettingsInTransaction(
            WorkspaceRepository workspaces, JdbcTemplate jdbc, Workspace workspace) {
        var saved = workspaces.saveAndFlush(workspace);
        insertSettings(jdbc, saved.getId());
        chooseTestBudgets(jdbc, saved.getId());
        return saved;
    }

    public static void insertSettings(JdbcTemplate jdbc, long workspaceId) {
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
        GitHubAppConfig cfg = new GitHubAppConfig(installationId, 1L, /* serverUrl */ null);
        Connection connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, cfg);
        connection.setDisplayName(workspace.getAccountLogin());
        var login = workspace.getAccountLogin();
        var accountType = workspace.getAccountType();
        if (accountType != null && login != null && !login.isBlank()) {
            ConnectionFixtures.confirmRoot(connection, new Connection.Root(installationId, accountType, login, null));
        }
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        long connectionId = WorkFixtures.inWorkspace(
                        workspace.getId(), () -> connectionRepository.saveAndFlush(connection))
                .getId();
        // Activation registers the server. Without it, no answer of the tool is stored.
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            WorkFixtures.registerServer(workspace.getId(), connectionId);
        if (workspace.getAccountType() == AccountType.ORG) {
            designate(workspace, connectionId);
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
        long connectionId = WorkFixtures.inWorkspace(
                        workspace.getId(), () -> connectionRepository.saveAndFlush(connection))
                .getId();
        // Activation registers the server. Without it, no answer of the tool is stored.
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            WorkFixtures.registerServer(workspace.getId(), connectionId);
        if (workspace.getAccountType() == AccountType.ORG) {
            designate(workspace, connectionId);
        }
    }

    /** The tables of one tool that say who reads a repository or project. */
    private enum Listed {
        GITHUB(
                "github.repository",
                "name_with_owner",
                "github.connected_repository",
                "github.repository_access",
                "connected_repository_id"),
        GITLAB(
                "gitlab.project",
                "path_with_namespace",
                "gitlab.connected_project",
                "gitlab.project_access",
                "connected_project_id");

        private final String place;
        private final String path;
        private final String connected;
        private final String access;
        private final String connectedId;

        Listed(String place, String path, String connected, String access, String connectedId) {
            this.place = place;
            this.path = path;
            this.connected = connected;
            this.access = access;
            this.connectedId = connectedId;
        }

        /** The ids of repositories and projects come from one sequence, so an id names one tool. */
        static Listed of(JdbcTemplate jdbc, long placeId) {
            return Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT 1 FROM gitlab.project WHERE id = ?)", Boolean.class, placeId))
                    ? GITLAB
                    : GITHUB;
        }

        String covered() {
            return " FROM %s m JOIN %s r ON r.%s = m.%s AND r.native_id = m.native_id AND r.server_id = m.server_id "
                    .formatted(connected, place, path, path);
        }

        /** Stores a person of the place with the role that this tool has for the permission. */
        void store(JdbcTemplate jdbc, long placeId, long userId, String permission) {
            if (this == GITHUB)
                jdbc.update(
                        "INSERT INTO github.repository_collaborator (repository_id, user_id, permission) VALUES (?, ?, ?)",
                        placeId,
                        userId,
                        permission);
            else
                jdbc.update(
                        "INSERT INTO gitlab.project_member (project_id, user_id, origin, access_level)"
                                + " VALUES (?, ?, 'DIRECT', ?)",
                        placeId,
                        userId,
                        switch (permission) {
                            case "READ" -> "GUEST";
                            case "TRIAGE" -> "REPORTER";
                            case "WRITE" -> "DEVELOPER";
                            case "MAINTAIN" -> "MAINTAINER";
                            default -> "OWNER";
                        });
        }

        /** The stored people of the place whose role reads the work. */
        String readers() {
            return this == GITHUB
                    ? " FROM github.repository_collaborator c JOIN provider_user u ON u.id = c.user_id WHERE c.repository_id = ?"
                    : " FROM gitlab.project_member c JOIN provider_user u ON u.id = c.user_id WHERE c.project_id = ?"
                            + " AND c.access_level IN ('REPORTER', 'DEVELOPER', 'MAINTAINER', 'OWNER')";
        }
    }

    /**
     * Records a complete list of the people of every repository and project the workspace takes, except
     * {@code restricted}, that names each current member with a role that reads code: Reporter on GitLab, read on
     * GitHub. Member Activity reads only the repositories that every member may read (ADR 0093 decision 1). A member
     * without an identity on a repository's provider gets no row, as at the provider. The test owns the rows and
     * listing time of {@code restricted}.
     */
    public static void everyMemberReads(JdbcTemplate jdbc, long workspaceId, Collection<Long> restricted) {
        for (var tool : Listed.values()) {
            var places = jdbc.query(
                    "SELECT DISTINCT r.id" + tool.covered() + "WHERE m.workspace_id = ?",
                    (row, number) -> row.getLong(1),
                    workspaceId);
            for (long place : places) {
                if (restricted.contains(place)) continue;
                var members = jdbc.query(
                        """
                        SELECT DISTINCT u.id FROM %s r
                        JOIN membership reader ON reader.workspace_id = ? AND reader.left_at IS NULL
                        JOIN identity i ON i.account_id = reader.account_id AND i.provider_team_id = ''
                            AND i.disabled_at IS NULL AND i.server_id = r.server_id
                        JOIN provider_user u ON u.server_id = i.server_id
                            AND u.provider_user_key = i.provider_user_key
                        WHERE r.id = ? AND NOT EXISTS (
                            SELECT 1 FROM %s)
                        """.formatted(
                                        tool.place,
                                        tool == Listed.GITHUB
                                                ? "github.repository_collaborator c WHERE c.repository_id = r.id AND c.user_id = u.id"
                                                : "gitlab.project_member c WHERE c.project_id = r.id AND c.user_id = u.id"),
                        (row, number) -> row.getLong(1),
                        workspaceId,
                        place);
                for (long member : members) tool.store(jdbc, place, member, tool == Listed.GITHUB ? "READ" : "TRIAGE");
                jdbc.update(
                        "UPDATE " + tool.place + " SET readers_listed_at = statement_timestamp() WHERE id = ?", place);
                listReaders(jdbc, List.of(place), Duration.ZERO);
            }
        }
    }

    /** A project whose latest sync observed all three GitLab features enabled. */
    public static void enabledGitLabFeatures(JdbcTemplate jdbc, long projectId) {
        jdbc.update("""
                UPDATE gitlab.project SET issues_access = ?, merge_requests_access = ?,
                    repository_access = ?, feature_access_read_at = ? WHERE id = ?
                """, "ENABLED", "ENABLED", "ENABLED", Timestamp.from(Instant.now()), projectId);
    }

    /**
     * Records a complete list of the people of one repository or project, as a sync stores it for every workspace: it
     * ended {@code age} ago, it replaced every stored person, and it named exactly {@code roles}, by stored user id. The
     * roles have GitHub's words, and a project gets the nearest role of GitLab.
     */
    public static void completeListing(
            JdbcTemplate jdbc, long placeId, Duration age, Map<Long, ? extends Enum<?>> roles) {
        var tool = Listed.of(jdbc, placeId);
        jdbc.update(
                tool == Listed.GITHUB
                        ? "DELETE FROM github.repository_collaborator WHERE repository_id = ?"
                        : "DELETE FROM gitlab.project_member WHERE project_id = ?",
                placeId);
        roles.forEach((user, role) -> tool.store(jdbc, placeId, user, role.name()));
        jdbc.update(
                "UPDATE " + tool.place
                        + " SET readers_listed_at = statement_timestamp() - make_interval(secs => ?) WHERE id = ?",
                (double) age.toSeconds(),
                placeId);
        listReaders(jdbc, List.of(placeId), age);
    }

    /**
     * The part of an {@code UPDATE} of {@code connected}, a table with its schema, that gives a proof the access that the
     * workspace has now. Without it, the proof that the statement writes does not count.
     */
    public static String withCurrentAccess(String connected) {
        return """
                (proof_connection_id, proof_access_generation) = (
                    SELECT source.connection_id, source.repository_access_generation FROM active_connection source
                    WHERE source.kind IN ('GITHUB','GITLAB') AND source.workspace_id = %1$s.workspace_id
                        AND source.connection_id = %1$s.connection_id)\
                """.formatted(connected.substring(connected.indexOf('.') + 1));
    }

    /** As {@link #withCurrentAccess}, for {@code github.connected_repository}. */
    public static final String WITH_CURRENT_ACCESS = withCurrentAccess("github.connected_repository");

    /** Every member of the workspace can now open the work in its GitHub repositories. */
    public static void openRepositories(JdbcTemplate jdbc, long workspaceId) {
        int opened = jdbc.update(
                "UPDATE github.connected_repository SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                workspaceId);
        if (opened == 0) throw new IllegalStateException("Expected a connected repository");
    }

    /** Nothing proves any more that a member can open the work in the GitHub repositories of the workspace. */
    public static void closeRepositories(JdbcTemplate jdbc, long workspaceId) {
        int closed = jdbc.update(
                "UPDATE github.connected_repository SET repository_visibility_confirmed_at=NULL, public_observation_at=NULL"
                        + " WHERE workspace_id=?",
                workspaceId);
        if (closed == 0) throw new IllegalStateException("Expected a connected repository");
    }

    /**
     * The list of one repository or project stopped before its end: the stored people stay and prove nothing, and each
     * workspace drops its readers and waits.
     */
    public static void stoppedListing(JdbcTemplate jdbc, long placeId) {
        var tool = Listed.of(jdbc, placeId);
        jdbc.update("UPDATE " + tool.place + " SET readers_listed_at = NULL WHERE id = ?", placeId);
        jdbc.update("""
                UPDATE %s SET visibility_class = 'RESTRICTED', proof_state = 'PENDING',
                    proof_reason = 'LISTING_INCOMPLETE', %s
                WHERE (server_id, native_id) = (SELECT server_id, native_id FROM %s WHERE id = ?)
                """.formatted(tool.connected, withCurrentAccess(tool.connected), tool.place), placeId);
    }

    /**
     * Records for every workspace of these private repositories or projects that the provider listed, {@code age} ago,
     * each stored person with a role that reads the work. The tables of readers are under row security and these rows
     * may be part of the test's open transaction, so the same connection binds each workspace and restores the one
     * before.
     */
    public static void listReaders(JdbcTemplate jdbc, Collection<Long> placeIds, Duration age) {
        for (Long placeId : placeIds) {
            var tool = Listed.of(jdbc, placeId);
            for (Map<String, Object> connected : jdbc.queryForList(
                    "SELECT m.id, m.workspace_id" + tool.covered() + "WHERE r.id = ? AND r.visibility = 'PRIVATE'",
                    placeId)) {
                jdbc.update(
                        """
                        UPDATE %s SET visibility_class = 'RESTRICTED', proof_state = 'PROVEN',
                            proof_reason = 'READERS_LISTED',
                            readers_synced_at = statement_timestamp() - make_interval(secs => ?), %s
                        WHERE id = ?
                        """.formatted(tool.connected, withCurrentAccess(tool.connected)),
                        (double) age.toSeconds(),
                        connected.get("id"));
                inWorkspace(jdbc, Objects.requireNonNull(connected.get("workspace_id")), bound -> {
                    bound.update(
                            "DELETE FROM " + tool.access + " WHERE " + tool.connectedId + " = ?", connected.get("id"));
                    bound.update(
                            "INSERT INTO " + tool.access + " (workspace_id, " + tool.connectedId
                                    + ", server_id, reader_native_id)"
                                    + " SELECT DISTINCT CAST(? AS bigint), CAST(? AS bigint), u.server_id, u.native_number"
                                    + tool.readers(),
                            connected.get("workspace_id"),
                            connected.get("id"),
                            placeId);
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
        readInWorkspace(jdbc, workspaceId, bound -> {
            write.accept(bound);
            return true;
        });
    }

    /** Item loads in a fixture transaction also resolve the acting connection in that workspace. */
    public static <T> T readInWorkspace(
            JdbcTemplate jdbc, Object workspaceId, Function<JdbcTemplate, @Nullable T> read) {
        return Objects.requireNonNull(jdbc.execute((ConnectionCallback<T>) connection -> {
            var bound = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            String before = bound.queryForObject(
                    "SELECT COALESCE(current_setting('hephaestus.owner_workspace', true), '')", String.class);
            boolean local = !connection.getAutoCommit();
            String set = "SELECT set_config('hephaestus.owner_workspace', ?, ?)";
            bound.queryForObject(set, String.class, workspaceId.toString(), local);
            T result;
            try {
                result = Objects.requireNonNull(read.apply(bound));
            } catch (RuntimeException | Error failure) {
                // A failed transaction rolls back its local setting. The owner fixture can run in auto-commit.
                if (!local) bound.queryForObject(set, String.class, before, false);
                throw failure;
            }
            bound.queryForObject(set, String.class, before, local);
            return result;
        }));
    }

    /** Makes this connection the only one whose people join, and the one that sets roles. */
    public static void designate(Workspace workspace, long connectionId) {
        designate(workspace.getId(), connectionId);
    }

    public static void designate(long workspaceId, long connectionId) {
        inWorkspace(monitorJdbc(), workspaceId, jdbc -> {
            jdbc.update(
                    "UPDATE connection SET sets_roles=false, people_can_join=false WHERE workspace_id=?", workspaceId);
            jdbc.update(
                    "UPDATE connection SET sets_roles=true, people_can_join=true WHERE workspace_id=? AND id=?",
                    workspaceId,
                    connectionId);
        });
    }

    public static @Nullable Long rolesConnection(Workspace workspace) {
        return readInWorkspace(
                        monitorJdbc(),
                        workspace.getId(),
                        jdbc -> jdbc.queryForList(
                                "SELECT id FROM connection WHERE workspace_id=? AND sets_roles",
                                Long.class,
                                workspace.getId()))
                .stream()
                .findFirst()
                .orElse(null);
    }

    /** Retained monitors in a fixture that exercises no live connection still need an owner. */
    public static long retainedSource(long workspaceId) {
        return readInWorkspace(
                monitorJdbc(),
                workspaceId,
                jdbc -> Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,config,server_url,origin)
                VALUES (?,'GITHUB',gen_random_uuid()::text,'DISCONNECTED','{"mode":"GITHUB_PAT"}',
                        'https://github.com','https://github.com') RETURNING id
                """, Long.class, workspaceId)));
    }

    /** Links an organization of GitHub. Seeds the link after its workspace and source have committed. */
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
                SELECT (SELECT s.organization_id FROM github.workspace_organization s JOIN connection c ON c.id=s.connection_id
                        WHERE s.workspace_id=w.id AND c.sets_roles) FROM workspace w WHERE w.id=?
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
                SELECT (SELECT s.group_id FROM gitlab.workspace_group s JOIN connection c ON c.id=s.connection_id
                        WHERE s.workspace_id=w.id AND c.sets_roles) FROM workspace w WHERE w.id=?
                """, Long.class, workspace.getId());
    }

    /** Reuse the transaction that saved a fixture. A separate owner connection cannot see an uncommitted grant. */
    static JdbcTemplate monitorJdbc() {
        for (var resource : TransactionSynchronizationManager.getResourceMap().entrySet()) {
            // Application code can receive this client, so never the connection of FixtureSql, which nothing inspects.
            // An owner statement in a transaction leaves its own connection here, and the map has no order.
            if (resource.getValue() instanceof ConnectionHolder holder
                    && !(resource.getKey() instanceof TransactionAwareDataSourceProxy)
                    && !(resource.getKey() instanceof PostgreSQLTestContainer.OwnerDataSource)) {
                return new JdbcTemplate(new SingleConnectionDataSource(holder.getConnection(), true));
            }
        }
        return PostgreSQLTestContainer.ownerJdbc();
    }

    /** The source of a test workspace. Fixtures with several sources pass the ID explicitly. */
    public static long sourceId(long workspaceId) {
        return readInWorkspace(
                monitorJdbc(),
                workspaceId,
                jdbc -> Objects.requireNonNull(jdbc.queryForObject("""
                SELECT id FROM connection WHERE workspace_id=? AND kind IN ('GITHUB','GITLAB')
                ORDER BY state='ACTIVE' DESC, id DESC LIMIT 1
                """, Long.class, workspaceId)));
    }

    /** The host that this connection reads from. */
    public static long providerOf(long workspaceId, long connectionId) {
        return readInWorkspace(monitorJdbc(), workspaceId, jdbc -> providerOf(jdbc, workspaceId, connectionId));
    }

    private static long providerOf(JdbcTemplate jdbc, long workspaceId, long connectionId) {
        // Fixtures that save a connection directly skip the namespace registration at activation.
        jdbc.update("""
                INSERT INTO integration_server(organization_id,type,server_url)
                SELECT w.organization_id,c.kind,c.server_url FROM connection c JOIN workspace w ON w.id=c.workspace_id
                WHERE c.id=? AND c.workspace_id=?
                ON CONFLICT ON CONSTRAINT uq_integration_server DO NOTHING
                """, connectionId, workspaceId);
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT p.id FROM connection c JOIN workspace w ON w.id=c.workspace_id
                JOIN integration_server p ON p.type=c.kind AND p.server_url=c.server_url
                    AND p.organization_id=w.organization_id AND p.workspace_id IS NULL
                WHERE c.id=? AND c.workspace_id=?
                """, Long.class, connectionId, workspaceId));
    }

    /** The connection that the workspace reads its members from, or its only one. */
    public static long connectionOf(Workspace workspace) {
        Long roles = rolesConnection(workspace);
        return roles == null ? sourceId(workspace.getId()) : roles;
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
}
