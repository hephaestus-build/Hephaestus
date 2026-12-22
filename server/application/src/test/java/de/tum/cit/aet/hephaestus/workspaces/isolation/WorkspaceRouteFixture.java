package de.tum.cit.aet.hephaestus.workspaces.isolation;

import static de.tum.cit.aet.hephaestus.workspaces.isolation.WorkspaceTwins.MARKER;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.JwtSigningKeyService;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ModelVisibility;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.platform.security.SecretBinding;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeCatalogInstallationManager;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeFiles;
import de.tum.cit.aet.hephaestus.practices.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.ScanDefinition;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.spi.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.LoginProviderRows;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Two team workspaces that hold the same work, record for record: the first is seeded here, through the API where a
 * route creates the record, and {@link WorkspaceTwins} writes the second. Both monitor one shared repository, and each
 * monitors a private one. One account owns both.
 *
 * <p>{@link #facts} names each id of the first workspace by its kind. A route case names the kind, never the id.
 */
abstract class WorkspaceRouteFixture extends AbstractWorkspaceIntegrationTest {
    private static final String LOGIN_PROVIDER = "route-sweep-outline";
    static final String SLUG = MARKER + "-lab";
    /** The key of the twin's connections, by which a provider's double tells the two workspaces apart. */
    static final String TWIN_KEY = "token-of-the-twin";

    private static final String PULL_REQUEST = "scm.pull_request";

    @Autowired
    protected WebTestClient client;

    @Autowired
    protected JsonMapper json;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private JwtSigningKeyService signingKeys;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private ItemIndexService itemIndex;

    @Autowired
    private ItemRepository items;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private PracticeFiles practiceFiles;

    @Autowired
    private PracticeCatalogInstallationManager catalogInstaller;

    @Autowired
    private LlmConnectionRepository llmConnections;

    @Autowired
    private LlmModelRepository llmModels;

    @Autowired
    private ReviewIntegrationData reviews;

    @Autowired
    private ScanReportTestData scans;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService entries;

    /** The ids of the first workspace by kind, such as {@code review} or {@code draftPractice}. */
    protected final Map<String, String> facts = new TreeMap<>();

    /** The values of {@link RouteCases#TEXTS} by name. */
    protected final Map<String, String> texts = new TreeMap<>();

    protected @Nullable WorkspaceTwins twins;

    /** The owner of both workspaces. */
    protected long owner;

    /** A member of the second workspace only. */
    protected long stranger;

    protected long instanceAdmin;

    private long nativeIds = 7_000;
    private int pullNumbers;
    private long rowIds = 5_500_000_000L;

    /** The version of the record that {@link #create} made last. */
    private String createdVersion = "";

    @AfterEach
    void endTwins() {
        if (twins != null) twins.close();
        twins = null;
        jdbc.update("DELETE FROM login_provider WHERE registration_id = ?", LOGIN_PROVIDER);
    }

    protected WorkspaceTwins twins() {
        return Objects.requireNonNull(twins, "seedTwins() runs first");
    }

    protected static String token(long account) {
        return "mock-jwt-member-" + account;
    }

    protected static String adminToken(long account) {
        return "mock-jwt-admin-" + account;
    }

    protected void seedTwins() {
        client = client.mutate()
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(16 * 1024 * 1024))
                .build();
        signingKeys.ensureActiveKey();
        IdentityProvider provider = ensureGitHubProvider();
        User caller = persistUser("route-owner");
        TestUserFactory.ensureAccountForUser(accountRepository, identities, caller);
        owner = accountId(caller);
        User outsider = persistUser("route-stranger");
        TestUserFactory.ensureAccountForUser(accountRepository, identities, outsider);
        stranger = accountId(outsider);
        instanceAdmin = Objects.requireNonNull(
                persistInstanceAdmin("Route instance admin").getId());
        Repository shared = repository(provider, "openshared/common");
        PullRequest sharedPull = pull(shared, caller, "Shared change");

        // Only an integration whose accounts people can link may be required of a new member.
        LoginProviderRows.insertDisabled(jdbc, LOGIN_PROVIDER);
        jdbc.update(
                "UPDATE login_provider SET type = 'OUTLINE', base_url = 'https://outline.example', enabled = true"
                        + " WHERE registration_id = ?",
                LOGIN_PROVIDER);

        var pair = new WorkspaceTwins(owner);
        twins = pair;
        pair.beforeSeed();
        Workspace first = createWorkspace(SLUG, "Amberlynx lab", MARKER + "-org", AccountType.ORG, caller);
        long ws = Objects.requireNonNull(first.getId());
        put("workspace", SLUG);
        put("workspaceId", ws);
        jdbc.update(
                "UPDATE workspace SET practices_enabled = true, team_mentor_enabled = true, public_activity_enabled = true,"
                        + " practice_default_feedback_mode = 'APPROVE_FIRST', monthly_llm_budget_usd = 25,"
                        + " support_resources = 'Ask the amberlynx desk' WHERE id = ?",
                ws);
        connectActivitySource(first, provider);
        put("connection", id("SELECT id FROM connection WHERE workspace_id = ?", ws));
        var work = seedWork(first, provider, caller, shared, sharedPull);
        seedMembers(first, provider);
        seedConnections(first);
        seedModels(first);
        var scenario = seedPractices(first, work);
        seedReviews(scenario);
        seedScan(first, scenario);
        seedTeam(first, scenario);
        text(
                "otherGroups",
                jdbc
                        .queryForList(
                                "SELECT slug FROM practice_group WHERE workspace_id = ? AND slug NOT IN (?, ?) ORDER BY slug",
                                String.class,
                                ws,
                                fact("group"),
                                fact("spareGroup"))
                        .stream()
                        .map(slug -> '"' + slug + '"')
                        .collect(Collectors.joining(",")));
        seedConversation(ws);
        seedSettings();

        pair.createTwin(ws);
        jdbc.update(
                "INSERT INTO membership(workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PROVIDER')",
                Long.parseLong(WorkspaceTwins.twinOf(Long.toString(ws))),
                stranger);
        sealTwinSecrets();
        pair.remember();
    }

    /** A stored secret opens only in the row that it was sealed for, so each copy needs one of its own. */
    private void sealTwinSecrets() {
        for (String kind : List.of("outlineConnection", "slackConnection")) {
            var connection = connections
                    .findById(Long.valueOf(WorkspaceTwins.twinOf(fact(kind))))
                    .orElseThrow();
            connection.setCredentials(new BearerToken(TWIN_KEY, null), credentials);
            connections.saveAndFlush(connection);
        }
        String workspace = WorkspaceTwins.twinOf(fact("workspaceId"));
        String slug = WorkspaceTwins.twinOf("amberlynx-llm");
        jdbc.update(
                "UPDATE workspace_llm_connection SET api_key = ? WHERE id = ?",
                TestSystemSecrets.systemSecrets(TestSystemSecrets.DEFAULT_KEY)
                        .sealText("k", SecretBinding.of("workspace_llm_connection.api_key", workspace, slug)),
                Long.valueOf(WorkspaceTwins.twinOf(fact("llmConnection"))));
    }

    // --- Work -------------------------------------------------------------------------------------------------------

    private record Work(PullRequest pull, long pullItem, long repositoryItem) {}

    private Repository repository(IdentityProvider provider, String name) {
        var repository = new Repository();
        repository.setNativeId(++nativeIds);
        repository.setProvider(provider);
        repository.setName(name.substring(name.indexOf('/') + 1));
        repository.setNameWithOwner(name);
        repository.setHtmlUrl("https://github.com/" + name);
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(Instant.now());
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        return repositories.saveAndFlush(repository);
    }

    private PullRequest pull(Repository repository, User author, String title) {
        var pull = new PullRequest();
        pull.setNativeId(++nativeIds);
        pull.setProvider(repository.getProvider());
        pull.setRepository(repository);
        pull.setNumber(++pullNumbers);
        pull.setTitle(title);
        pull.setBody(title + " in full.");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/" + pullNumbers);
        pull.setCreatedAt(Instant.now().minusSeconds(7200));
        pull.setUpdatedAt(Instant.now().minusSeconds(7200));
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        return pulls.saveAndFlush(pull);
    }

    private Work seedWork(
            Workspace first, IdentityProvider provider, User caller, Repository shared, PullRequest sharedPull) {
        long ws = Objects.requireNonNull(first.getId());
        nativeIds = 6_000_000_000L;
        Repository own = repository(provider, MARKER + "-org/course");
        PullRequest pull = pull(own, caller, "Amberlynx change");
        User developer = scmUser(provider, MARKER + "-dev");
        pull(own, developer, "Amberlynx open change");
        for (Repository repository : List.of(shared, own)) {
            monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                    first, repository.getNameWithOwner(), repository.getNativeId()));
        }
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at = now(), public_observation_at = now()"
                        + " WHERE workspace_id = ?",
                ws);
        long sharedItem = itemIndex
                .upsert(new ItemRegistration(
                        ws, ScmItemEvents.REPOSITORY, Objects.requireNonNull(shared.getId()), null, null))
                .itemId();
        itemIndex.upsert(new ItemRegistration(
                ws, ScmItemEvents.PULL_REQUEST, Objects.requireNonNull(sharedPull.getId()), sharedItem, null));
        long repositoryItem = itemIndex
                .upsert(new ItemRegistration(
                        ws, ScmItemEvents.REPOSITORY, Objects.requireNonNull(own.getId()), null, null))
                .itemId();
        long pullItem = itemIndex
                .upsert(new ItemRegistration(
                        ws, ScmItemEvents.PULL_REQUEST, Objects.requireNonNull(pull.getId()), repositoryItem, null))
                .itemId();
        put("repositoryItem", repositoryItem);
        put("repository", own.getId());
        put("repo", own.getNameWithOwner());
        put("url", pull.getHtmlUrl());
        put("item", pullItem);

        put("login", developer.getLogin());
        put("user", developer.getId());
        for (User actor : List.of(caller, developer)) {
            replica(() -> insert(
                    "activity_event",
                    row(
                            "workspace_id",
                            ws,
                            "event_key",
                            MARKER + "-" + actor.getLogin(),
                            "event_type",
                            "PULL_REQUEST_OPENED",
                            "occurred_at",
                            Timestamp.from(Instant.now().minusSeconds(3600)),
                            "actor_id",
                            actor.getId(),
                            "repository_id",
                            own.getId(),
                            "target_type",
                            "PULL_REQUEST",
                            "target_id",
                            pull.getId())));
        }
        jdbc.update(
                "WITH added AS (INSERT INTO organization(login, native_id, provider_id, created_at, updated_at)"
                        + " VALUES (?, ?, ?, now(), now()) RETURNING id)"
                        + " UPDATE workspace SET organization_id = (SELECT id FROM added) WHERE id = ?",
                MARKER + "-org",
                ++nativeIds,
                provider.getId(),
                ws);
        long team = seedScmTeam(provider, developer, own);
        put("scmTeam", team);
        put("scmTeamName", MARKER + "-scm-team");
        jdbc.update(
                "INSERT INTO workspace_team_settings(workspace_id, team_id, hidden) VALUES (?, ?, false)", ws, team);
        return new Work(pull, pullItem, repositoryItem);
    }

    private long seedScmTeam(IdentityProvider provider, User member, Repository repository) {
        long team = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team(name, slug, organization, privacy, html_url, native_id, provider_id, created_at, updated_at)"
                        + " VALUES (?, ?, ?, 'VISIBLE', ?, ?, ?, now(), now()) RETURNING id",
                Long.class,
                MARKER + "-scm-team",
                MARKER + "-scm-team",
                MARKER + "-org",
                "https://github.com/orgs/" + MARKER + "-org/teams/scm",
                ++nativeIds,
                provider.getId()));
        jdbc.update(
                "INSERT INTO team_membership(team_id, user_id, role) VALUES (?, ?, 'MEMBER')", team, member.getId());
        jdbc.update(
                "INSERT INTO team_repository_permission(team_id, repository_id, permission) VALUES (?, ?, 'WRITE')",
                team,
                repository.getId());
        put(
                "label",
                Long.toString(Objects.requireNonNull(jdbc.queryForObject(
                        "INSERT INTO label(name, color, repository_id, native_id, provider_id) VALUES (?, 'ff0000', ?, ?, ?)"
                                + " RETURNING id",
                        Long.class,
                        MARKER + "-label",
                        repository.getId(),
                        ++nativeIds,
                        provider.getId()))));
        return team;
    }

    private User scmUser(IdentityProvider provider, String login) {
        return userRepository.saveAndFlush(TestUserFactory.createUser(++nativeIds, login, provider));
    }

    // --- People -----------------------------------------------------------------------------------------------------

    private void seedMembers(Workspace first, IdentityProvider provider) {
        User developer = userRepository
                .findByLoginAndProviderId(MARKER + "-dev", Objects.requireNonNull(provider.getId()))
                .orElseThrow();
        put("member", member(first, developer, WorkspaceRole.MEMBER));
        put("admin", member(first, scmUser(provider, MARKER + "-admin"), WorkspaceRole.ADMIN));
        call(HttpMethod.POST, "/members/assign", "{'accountId':'${member}','role':'ADMIN'}");
        long guest = member(first, scmUser(provider, MARKER + "-guest"), WorkspaceRole.MEMBER);
        jdbc.update("UPDATE membership SET hidden = true, left_at = now() WHERE account_id = ?", guest);
        long ws = Objects.requireNonNull(first.getId());
        UUID grant = UUID.randomUUID();
        put("grant", grant);
        UUID session = UUID.randomUUID();
        Timestamp later = Timestamp.from(Instant.now().plus(Duration.ofDays(30)));
        insert(
                "client_session",
                row(
                        "id", session,
                        "account_id", owner,
                        "client_id", "https://client.example/" + MARKER,
                        "client_kind", "MCP_CLIENT",
                        "session_expires_at", later));
        replica(() -> insert(
                "mcp_client_grant",
                row(
                        "id",
                        grant,
                        "account_id",
                        owner,
                        "workspace_id",
                        ws,
                        "client_id",
                        "https://client.example/" + MARKER,
                        "client_name",
                        "Amberlynx client",
                        "client_session_id",
                        session,
                        "status",
                        "ACTIVE",
                        "approved_at",
                        Timestamp.from(Instant.now()),
                        "expires_at",
                        later,
                        "resource",
                        "https://hephaestus.example/mcp",
                        "redirect_uri",
                        "https://client.example/callback",
                        "scopes",
                        "workspace:read")));
    }

    private long member(Workspace first, User user, WorkspaceRole role) {
        TestUserFactory.ensureAccountForUser(accountRepository, identities, user);
        long account = accountId(user);
        workspaceMembershipService.createMembership(first, account, role);
        return account;
    }

    // --- Connections ------------------------------------------------------------------------------------------------

    private void seedConnections(Workspace first) {
        long ws = Objects.requireNonNull(first.getId());
        long slack = connection(
                first,
                IntegrationKind.SLACK,
                "TAMBERLYNX",
                new ConnectionConfig.SlackConfig("TAMBERLYNX", null, null, Set.of()));
        long outline = connection(
                first,
                IntegrationKind.OUTLINE,
                MARKER + "-outline",
                new ConnectionConfig.OutlineConfig("https://outline.example", null, null, Set.of()));
        put("slackConnection", slack);
        put("outlineConnection", outline);
        put("channel", "CAMBERLYNX");
        put("collection", UUID.randomUUID());
        UUID repair = UUID.randomUUID();
        put("repair", repair);
        text("repairHash", WorkspaceTwins.HASH);
        Timestamp now = Timestamp.from(Instant.now());
        replica(() -> {
            insert(
                    "slack_monitored_channel",
                    row(
                            "workspace_id", ws,
                            "slack_team_id", "TAMBERLYNX",
                            "slack_channel_id", "CAMBERLYNX",
                            "channel_name", MARKER + "-channel",
                            "consent_state", "ACTIVE"));
            insert(
                    "slack_channel_consent_event",
                    row(
                            "workspace_id", ws,
                            "slack_channel_id", "CAMBERLYNX",
                            "to_state", "ACTIVE",
                            "actor_account_id", owner,
                            "reason", "The amberlynx pilot starts"));
            insert(
                    "outline_collection",
                    row(
                            "workspace_id",
                            ws,
                            "connection_id",
                            outline,
                            "collection_id",
                            fact("collection"),
                            "name",
                            "Amberlynx handbook",
                            "state",
                            "ENABLED",
                            "sync_status",
                            "COMPLETE",
                            "updated_at",
                            now));
            insert(
                    "sync_job",
                    row(
                            "workspace_id", ws,
                            "connection_id", outline,
                            "kind", "OUTLINE",
                            "type", "RECONCILIATION",
                            "trigger_source", "MANUAL",
                            "status", "RUNNING",
                            "started_at", now,
                            "heartbeat_at", now,
                            "triggered_by_account_id", owner));
            insert(
                    "sync_job",
                    row(
                            "workspace_id", ws,
                            "connection_id", Long.parseLong(fact("connection")),
                            "kind", "GITHUB",
                            "type", "RECONCILIATION",
                            "trigger_source", "MANUAL",
                            "status", "FAILED",
                            "started_at", now,
                            "finished_at", now,
                            "error_summary", "The amberlynx sync stopped"));
            insert(
                    "provider_event",
                    row(
                            "workspace_id",
                            ws,
                            "provider",
                            "github",
                            "subject",
                            "github." + MARKER + "-org.course.push",
                            "scope_key",
                            ws + ":github." + MARKER + "-org.course",
                            "delivery_key",
                            MARKER + "-delivery",
                            "payload",
                            "{}".getBytes(StandardCharsets.UTF_8),
                            "state",
                            "DEAD",
                            "ended_at",
                            now,
                            "error_class",
                            "java.lang.IllegalStateException"));
            insert(
                    "provider_resource_repair",
                    row(
                            "id",
                            repair,
                            "identity_hash",
                            WorkspaceTwins.HASH,
                            "kind",
                            "GITHUB",
                            "origin",
                            "https://github.com",
                            "resource_type",
                            "INSTALLATION",
                            "parent_id",
                            MARKER + "-org",
                            "resource_id",
                            MARKER + "-resource",
                            "state",
                            "CONFIRMATION_REQUIRED"));
            insert(
                    "connection_provider_repair",
                    row(
                            "workspace_id",
                            ws,
                            "connection_id",
                            Long.parseLong(fact("connection")),
                            "repair_id",
                            repair,
                            "credentials_generation",
                            0L,
                            "lifecycle_generation",
                            0L,
                            "connection_version",
                            0L));
        });
        put("outlineJob", id("SELECT id FROM sync_job WHERE workspace_id = ? AND kind = 'OUTLINE'", ws));
        put("deadLetter", id("SELECT id FROM provider_event WHERE workspace_id = ?", ws));
    }

    private long connection(Workspace first, IntegrationKind kind, String key, ConnectionConfig config) {
        var connection = new Connection(first, kind, key, config);
        connection.setDisplayName("Amberlynx " + kind);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("token-of-" + kind, null), credentials);
        return Objects.requireNonNull(connections.saveAndFlush(connection).getId());
    }

    // --- Models -----------------------------------------------------------------------------------------------------

    private void seedModels(Workspace first) {
        long ws = Objects.requireNonNull(first.getId());
        create("llmConnection", "/llm/connections", """
                {'slug':'amberlynx-llm','displayName':'Amberlynx models','baseUrl':'https://8.8.8.8/v1',
                 'apiProtocol':'openai-completions','authMode':'BEARER','apiKey':'k-amberlynx','enabled':true}""");
        // A model of the instance that only this workspace may use.
        put("grantedModel", grantedModel(ws));
        create("llmModel", "/llm/connections/${llmConnection}/models", """
                {'slug':'amberlynx-model','displayName':'Amberlynx model','upstreamModelId':'amberlynx-large',
                 'enabled':true,'operatedBy':'PROVIDER','pricingMode':'PRICED','per1mInputUsd':1,'per1mOutputUsd':2,'contextWindow':128000,
                 'maxOutputTokens':8000}""");
        for (String purpose : List.of("CONVERSATION", "PRACTICE_REVIEW"))
            call(
                    HttpMethod.PUT,
                    "/model-assignments/" + purpose + "?dataHandlingTier=CLOUD",
                    "{'enabled':true,'workspaceModelId':'${llmModel}'}");
        replica(() -> insert(
                "llm_usage_event",
                row(
                        "workspace_id", ws,
                        "job_type", "PRACTICE_REVIEW",
                        "source_type", "REVIEW_JOB",
                        "source_id", UUID.randomUUID(),
                        "model", MARKER + "-model",
                        "model_kind", "CHAT",
                        "funding_source", "INSTANCE",
                        "pricing_state", "PRICED",
                        "cost_usd", new BigDecimal("1.25"),
                        "usage_provenance", "PROXY")));
    }

    private long grantedModel(long ws) {
        var connection = llmConnections.save(LlmCatalogTestFixtures.connection(MARKER + "-instance"));
        var model = LlmCatalogTestFixtures.cloudModel(connection, MARKER + "-granted", MARKER + "-granted-large");
        model.setVisibility(ModelVisibility.GRANTED);
        long id = Objects.requireNonNull(llmModels.save(model).getId());
        jdbc.update(
                "INSERT INTO llm_model_workspace_grant(model_id, workspace_id, granted_at) VALUES (?, ?, now())",
                id,
                ws);
        return id;
    }

    // --- Practices --------------------------------------------------------------------------------------------------

    private ReviewIntegrationData.Scenario seedPractices(Workspace first, Work work) {
        long ws = Objects.requireNonNull(first.getId());
        for (String slug : List.of("amberlynx-group", "amberlynx-spare-group"))
            call(HttpMethod.POST, "/practice-groups", """
                    {'slug':'%s','name':'Amberlynx %s','description':'What amberlynx values','color':null,'icon':null,
                     'position':null,'shownToPeople':true}""".formatted(slug, slug));
        put("group", "amberlynx-group");
        put("spareGroup", "amberlynx-spare-group");
        var definition =
                DefinitionTestFixtures.definition("Amberlynx describes the change", "Amberlynx explains the change.");
        Practice practice = practice(ws, "amberlynx-describe", PULL_REQUEST, definition);
        put("practice", practice.getSlug());
        text("practiceDefinition", json.writeValueAsString(DefinitionTestFixtures.authoring(definition)));
        text(
                "practiceFiles",
                json.readTree(files(definition, "Another criterion."))
                        .path("files")
                        .toString());
        put("practiceVersion", practice.getCurrentVersion().getId());
        call(HttpMethod.PUT, "/practices/${practice}/group", "{'groupSlug':'${group}'}");

        put(
                "draftVersion",
                call(
                                HttpMethod.PUT,
                                "/practice-drafts/amberlynx-draft",
                                files(definition, "Amberlynx tries a first draft."))
                        .path("versionId")
                        .asString(""));
        put("draftPractice", "amberlynx-draft");
        JsonNode proposal = call(
                HttpMethod.PUT,
                "/practice-drafts/${practice}",
                files(definition, "Amberlynx tries a stricter criterion."));
        put("proposal", proposal.path("versionId").asString(""));
        practice(ws, "amberlynx-unused", PULL_REQUEST, definition);
        seedCatalogPractices(ws);
        put("unusedPractice", "amberlynx-unused");
        create("schedule", "/practices/review-schedules", """
                {'itemKind':'scm.pull_request','cadence':'WEEKLY','enabled':true,'lookbackDays':7,'budgetUsd':null}""");
        text("scheduleVersion", createdVersion);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        text("windowStart", now.minus(7, ChronoUnit.DAYS).toString());
        text("windowEnd", now.toString());
        create("batch", "/practices/review-batches", """
                {'itemKind':'scm.pull_request','from':'${windowStart}','to':'${windowEnd}','budgetUsd':null}""");
        text("batchVersion", createdVersion);
        return new ReviewIntegrationData.Scenario(
                first,
                accountRepository.findById(owner).orElseThrow(),
                practice,
                items.findByIdAndWorkspaceId(work.pullItem(), ws).orElseThrow());
    }

    /**
     * The catalog's practices as a workspace installs them, with one practice and one group under a name of their own: a
     * catalog slug is the same in every workspace, so it cannot show whose practice an answer holds.
     */
    private void seedCatalogPractices(long ws) {
        catalogInstaller.install(ws);
        String practice = id(
                "SELECT slug FROM practice WHERE workspace_id = ? AND catalog_slug IS NOT NULL AND group_id IS NOT NULL"
                        + " ORDER BY slug LIMIT 1",
                ws);
        String group = id(
                "SELECT g.slug FROM practice p JOIN practice_group g ON g.id = p.group_id WHERE p.workspace_id = ? AND p.slug = ?",
                ws,
                practice);
        // Another group: the practice goes back to the catalog's group, which has to keep its name.
        String renamed = id(
                "SELECT slug FROM practice_group WHERE workspace_id = ? AND catalog_slug IS NOT NULL AND slug <> ?"
                        + " ORDER BY slug LIMIT 1",
                ws,
                group);
        text("catalogPractice", practice);
        text("catalogGroup", renamed);
        put("releasePractice", MARKER + "-release");
        put("releaseGroup", MARKER + "-release-group");
        // A slug never changes in the product, so its trigger has to stay out of this.
        replica(() -> {
            jdbc.update(
                    "UPDATE practice SET slug = ? WHERE workspace_id = ? AND slug = ?",
                    fact("releasePractice"),
                    ws,
                    practice);
            jdbc.update(
                    "UPDATE practice_group SET slug = ? WHERE workspace_id = ? AND slug = ?",
                    fact("releaseGroup"),
                    ws,
                    renamed);
            // The catalog has moved the practice since its installation, so the workspace has a release to decide on.
            jdbc.update(
                    "UPDATE practice SET catalog_base = jsonb_set(catalog_base, '{groupSlug}', '\"earlier-group\"')"
                            + " WHERE workspace_id = ? AND slug = ?",
                    ws,
                    fact("releasePractice"));
        });
    }

    private Practice practice(long ws, String slug, String kind, PracticeDefinition definition) {
        return Objects.requireNonNull(transactions.execute(status -> versions.create(
                new PracticeVersionService.NewPractice(ws, slug, new ItemKind(kind), definition, null, 0, owner))));
    }

    private String files(PracticeDefinition definition, String criteria) {
        var folder = practiceFiles.write(new CatalogPracticeDocument(
                new ItemKind(PULL_REQUEST), null, DefinitionTestFixtures.withCriteria(definition, criteria)));
        return json.writeValueAsString(Map.of("files", folder));
    }

    // --- Reviews ----------------------------------------------------------------------------------------------------

    private void seedReviews(ReviewIntegrationData.Scenario scenario) {
        Instant at = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS);
        Result result = reviews.result(scenario, ResultOutcome.NOT_MET, at);
        reviews.job(result);
        put("review", result.getReviewId());
        put("result", result.getId());
        put("problem", id("SELECT id FROM problem WHERE result_id = ?", result.getId()));
        put("mark", reviews.mark(result, ResultMarkKind.ACCEPTED, owner).getId());
        // Staff mark what a review told nobody in person.
        var unread = reviews.onOtherWork(scenario);
        UUID operational = teams.resultWithProblem(
                unread,
                "OPERATIONAL",
                null,
                "ITEM_REVISION",
                Objects.requireNonNull(unread.item().getId()),
                "amberlynx-revision",
                null,
                at);
        put("operationalResult", operational);
        replica(() -> jdbc.update(
                "UPDATE result_mark SET result_id = ?, reason = 'Amberlynx agrees' WHERE id = ?",
                operational,
                UUID.fromString(fact("mark"))));
        put("feedback", feedback(result, "ON_WORK", "DELIVERED", null));
        copy(fact("feedback"), "POSTED");
        put("pageFeedback", feedback(result, "PRACTICE_PAGE", "DELIVERED", null));

        UUID operation = UUID.randomUUID();
        put("operation", operation);
        asJobOf(
                Objects.requireNonNull(scenario.workspace().getId()),
                () -> jdbc.update(
                        "INSERT INTO card_command(operation_id, workspace_id, feedback_id, copy_feedback_id, command, state,"
                                + " confirmed_at, settled_at) SELECT ?, workspace_id, id, id, 'WITHDRAW', 'DONE', now(), now()"
                                + " FROM feedback WHERE id = ?",
                        operation,
                        UUID.fromString(fact("pageFeedback"))));
        insert(
                "feedback_decision",
                row(
                        "id",
                        UUID.randomUUID(),
                        "workspace_id",
                        scenario.workspace().getId(),
                        "feedback_id",
                        UUID.fromString(fact("feedback")),
                        "action",
                        "RESTORE",
                        "actor_account_id",
                        owner,
                        "note",
                        "Amberlynx keeps this note"));

        var failed = reviews.result(reviews.onOtherWork(scenario), ResultOutcome.NOT_MET, at);
        put("failedFeedback", feedback(failed, "ON_WORK", "FAILED", "DEADLINE_PASSED"));
        put("failedReview", failed.getReviewId());
        put("failedItem", failed.getItemId());
        copy(fact("failedFeedback"), "FAILED");
        var unconfirmed = reviews.result(reviews.onOtherWork(scenario), ResultOutcome.NOT_MET, at);
        put("unconfirmedFeedback", feedback(unconfirmed, "ON_WORK", "UNCONFIRMED", "DELIVERY_UNCONFIRMED"));
        copy(fact("unconfirmedFeedback"), "WRITE_STARTED");

        put(
                "queuedReview",
                reviews.queuedReviewOfOnePerson(reviews.onOtherWork(scenario), owner)
                        .getId());
        // The card reads the texts of the problem, and each reader of a list needs a text with the marker.
        for (String table : List.of("result", "problem"))
            replica(() -> jdbc.update(
                    "UPDATE " + table
                            + " SET summary = summary || ' amberlynx', explanation = explanation || ' amberlynx'"
                            + " WHERE workspace_id = ?",
                    scenario.workspace().getId()));
        call(
                HttpMethod.PUT,
                "/practices/feedback/${pageFeedback}/response",
                "{'usefulness':'HELPFUL','resolution':null,'comment':'Amberlynx agrees'}");
        var card = call(HttpMethod.GET, "/practices/feedback/${pageFeedback}/card", null);
        text("cardRevision", card.path("revision").asString(""));
    }

    private String feedback(Result basis, String destination, String state, @Nullable String reason) {
        UUID id = UUID.randomUUID();
        var at = Timestamp.from(basis.getRecordedAt());
        jdbc.update(
                "INSERT INTO feedback(id, workspace_id, review_id, item_id, person_account_id, destination, state,"
                        + " stop_reason, body, checks, created_at, delivered_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'Amberlynx reads this note', '{}'::jsonb, ?, ?)",
                id,
                basis.getWorkspaceId(),
                basis.getReviewId(),
                basis.getItemId(),
                owner,
                destination,
                state,
                reason,
                at,
                state.equals("DELIVERED") ? at : null);
        jdbc.update(
                "INSERT INTO feedback_basis(id, workspace_id, feedback_id, result_id, person_account_id, ordinal)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?, 0)",
                basis.getWorkspaceId(),
                id,
                basis.getId(),
                owner);
        return id.toString();
    }

    private void copy(String feedback, String state) {
        UUID id = UUID.randomUUID();
        boolean posted = state.equals("POSTED");
        jdbc.update(
                "INSERT INTO feedback_copy(id, workspace_id, feedback_id, kind, position, state, body, external_ref,"
                        + " write_started_at, posted_at, write_key)"
                        + " SELECT ?, workspace_id, id, 'SUMMARY', 0, ?, NULL, ?, ?, ?, ? FROM feedback WHERE id = ?",
                id,
                state,
                posted ? MARKER + ":" + id : null,
                state.equals("PLANNED") ? null : Timestamp.from(Instant.now()),
                posted ? Timestamp.from(Instant.now()) : null,
                id.toString(),
                UUID.fromString(feedback));
    }

    private void seedScan(Workspace first, ReviewIntegrationData.Scenario scenario) {
        long ws = Objects.requireNonNull(first.getId());
        var original =
                DefinitionTestFixtures.definition("Amberlynx keeps files small", "Amberlynx splits a large file.");
        var definition = new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                null,
                original.about(),
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                null,
                new ScanDefinition(
                        new ItemKind("scm.file"),
                        List.of("**/*"),
                        List.of(),
                        List.of("**/*"),
                        new PracticeReads(
                                "3.1.0",
                                List.of(new PracticeReadSource(
                                        new SourceKind("scm.repository.tree"), ReadNeed.COMPLETE)))),
                false,
                original.guidance(),
                null);
        Practice practice = practice(ws, "amberlynx-scan", PULL_REQUEST, definition);
        put("scanPractice", practice.getSlug());
        long file = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, parent_id, path, created_at)"
                        + " VALUES (?, 'scm.file', ?, 'src/Amberlynx.java', now()) RETURNING id",
                Long.class,
                ws,
                Long.parseLong(fact("repositoryItem"))));
        var scanned = new ScanReportTestData.Scenario(
                new ReviewIntegrationData.Scenario(first, scenario.account(), practice, scenario.item()),
                items.findByIdAndWorkspaceId(Long.parseLong(fact("repositoryItem")), ws)
                        .orElseThrow(),
                items.findByIdAndWorkspaceId(file, ws).orElseThrow());
        Instant at = Instant.now().minusSeconds(1800).truncatedTo(ChronoUnit.MICROS);
        Review scan = scans.scan(scanned, ReviewStatus.COMPLETE, at);
        put("scan", scan.getId());
        UUID found = scans.result(scanned, scan).getId();
        replica(() -> jdbc.update("UPDATE problem SET summary = 'Amberlynx file problem' WHERE result_id = ?", found));
        put(
                "runningScan",
                scans.scan(scanned, ReviewStatus.RUNNING, at.plusSeconds(60)).getId());
    }

    // --- Teams ------------------------------------------------------------------------------------------------------

    private void seedTeam(Workspace first, ReviewIntegrationData.Scenario scenario) {
        long ws = Objects.requireNonNull(first.getId());
        create("team", "/admin/team-projects", "{'name':'Amberlynx project','requestKey':'${new}'}");
        create("spareTeam", "/admin/team-projects", "{'name':'Amberlynx second project','requestKey':'${new}'}");
        call(HttpMethod.PUT, "/admin/team-projects/${team}/members/" + owner, null);
        call(HttpMethod.PUT, "/admin/team-projects/${team}/members/${member}", null);
        call(HttpMethod.POST, "/admin/team-projects/${spareTeam}/join-link", null);
        put("joinToken", MARKER + "A".repeat(34));
        jdbc.update("UPDATE project_team_join_link SET token = ? WHERE workspace_id = ?", fact("joinToken"), ws);
        call(HttpMethod.POST, "/admin/team-projects/${team}/join-link", null);
        jdbc.update(
                "UPDATE project_team_join_link SET token = ? WHERE team_id = ?::uuid",
                MARKER + "B".repeat(34),
                fact("team"));
        call(
                HttpMethod.PUT,
                "/admin/team-projects/${team}/work-end",
                "{'endsOn':'%s','confirm':true}"
                        .formatted(LocalDate.now(ZoneOffset.UTC).plusDays(60)));
        Practice board = practice(ws, "amberlynx-board", "team.board", DefinitionTestFixtures.teamBoard());
        put("boardPractice", board.getId());
        put("boardPracticeSlug", board.getSlug());
        String setup = call(
                        HttpMethod.POST,
                        "/admin/team-projects/${team}/review-setup",
                        "{'practiceIds':['${boardPractice}'],'requestKey':'${new}'}")
                .path("id")
                .asString("");
        put("setup", setup);

        UUID team = UUID.fromString(fact("team"));
        long teamItem = teams.teamItem(first, team, "team.board");
        long item = teams.item(first, "team.board", teamItem);
        put("teamItem", teamItem);
        Instant at = Instant.now().minusSeconds(3000).truncatedTo(ChronoUnit.MICROS);
        var onBoard = new ReviewIntegrationData.Scenario(
                first,
                scenario.account(),
                board,
                items.findByIdAndWorkspaceId(item, ws).orElseThrow());
        UUID earlier = teams.version(first, teamItem, owner);
        teamReview(first, onBoard, team, item, earlier, at.minusSeconds(600));
        UUID version =
                teams.capturedBoard(first, teamItem, owner, "Amberlynx cups").versionId();
        UUID result = teamReview(first, onBoard, team, item, version, at);
        String review = id("SELECT review_id FROM result WHERE id = ?", result);
        put("version", version);
        put("teamReview", review);
        put("teamProblem", teams.problemOf(result));
        put("teamResult", result);
        put("boardItem", item);
        call(HttpMethod.PUT, "/practices/${boardPracticeSlug}/group", "{'groupSlug':'${group}'}");
        UUID source = UUID.randomUUID();
        put("source", source);
        replica(() -> {
            jdbc.update("UPDATE team_item_version SET title = 'Amberlynx board' WHERE workspace_id = ?", ws);
            jdbc.update("UPDATE team_snapshot SET source_key = ? WHERE version_id = ?", source, version);
            jdbc.update(
                    "UPDATE review SET feedback_producer = 'OBSERVATIONS' WHERE workspace_id = ? AND audience = 'TEAM'",
                    ws);
            jdbc.update("UPDATE problem SET identity = 'key:amberlynx' WHERE id = ?", teams.problemOf(result));
        });
        UUID thread = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_thread(id, workspace_id, team_id, kind, review_id, last_seq, created_at)"
                        + " VALUES (?, ?, ?, 'REVIEW', ?, 1, now())",
                thread,
                ws,
                team,
                UUID.fromString(review));
        UUID message = UUID.randomUUID();
        put("message", message);
        jdbc.update(
                "INSERT INTO team_message(id, created_at, workspace_id, team_id, thread_id, seq, kind,"
                        + " author_account_id, body) VALUES (?, now(), ?, ?, ?, 1, 'MEMBER', ?, 'Amberlynx asks why')",
                message,
                ws,
                team,
                thread,
                owner);
        UUID decision = UUID.randomUUID();
        put("decision", decision);
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, root_id, version_id, practice_id,"
                        + " problem_identity, state, note, decided_by, decided_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 'key:amberlynx', 'OPEN', 'Amberlynx keeps it', ?, now())",
                decision,
                ws,
                team,
                decision,
                version,
                board.getId(),
                owner);
        seedTrial(ws, review);
        text("document", Base64.getEncoder().encodeToString(resource("team-review/figma-v1.json")));
    }

    private static byte[] resource(String path) {
        try {
            return new ClassPathResource(path).getContentAsByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private UUID teamReview(
            Workspace first, ReviewIntegrationData.Scenario board, UUID team, long item, UUID version, Instant at) {
        UUID result =
                teams.resultWithProblem(board, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null, at);
        teams.link(first, result, team);
        jdbc.update(
                "UPDATE review SET sealed_at = ?, completed_at = ?, status = 'COMPLETE' WHERE id ="
                        + " (SELECT review_id FROM result WHERE id = ?)",
                Timestamp.from(at),
                Timestamp.from(at.plusSeconds(60)),
                result);
        jdbc.update(
                "UPDATE review_item SET result_id = ?, state = 'JUDGED' WHERE review_id ="
                        + " (SELECT review_id FROM result WHERE id = ?)",
                result,
                result);
        replica(() -> {
            jdbc.update("UPDATE result SET summary = 'Amberlynx result' WHERE id = ?", result);
            jdbc.update("UPDATE problem SET summary = 'Amberlynx problem' WHERE result_id = ?", result);
        });
        return result;
    }

    /** A finished trial of the owner: the record of a team review of its own, as a trial that found nothing. */
    private void seedTrial(long ws, String teamReview) {
        UUID trial = UUID.randomUUID();
        put("trial", trial);
        String report = json.writeValueAsString(new TrialReport(TrialReport.VERSION, List.of(), null));
        replica(() -> {
            jdbc.update(
                    "INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(r) || jsonb_build_object("
                            + "'id', ?::text, 'origin', 'TRIAL', 'requested_by_id', ?, 'report', ?::jsonb))).*"
                            + " FROM review r WHERE id = ?",
                    trial.toString(),
                    owner,
                    report,
                    UUID.fromString(teamReview));
            for (String table : List.of("review_practice", "review_item"))
                jdbc.update(
                        "INSERT INTO %1$s SELECT (jsonb_populate_record(NULL::%1$s, to_jsonb(r) || jsonb_build_object('review_id', ?::text))).* FROM %1$s r WHERE review_id = ?"
                                .formatted(table),
                        trial.toString(),
                        UUID.fromString(teamReview));
            jdbc.update(
                    "UPDATE review_item SET state = 'TRIED', result_id = NULL WHERE workspace_id = ? AND review_id = ?",
                    ws,
                    trial);
        });
    }

    // --- Conversation -----------------------------------------------------------------------------------------------

    private void seedConversation(long ws) {
        call(HttpMethod.PUT, "/onboarding/me/ai-choice", "{'choice':'CLOUD'}");
        call(HttpMethod.POST, "/conversation/turns", "{'text':'What does amberlynx need next?','requestId':'${new}'}");
        transactions.executeWithoutResult(status -> {
            ownerScope.ofJob(owner);
            var conversation = conversations.findOrCreateMain(ws, owner);
            entries.append(ws, conversation.getId(), ConversationLedgerFixtures.hephaestus("Amberlynx answers here"));
        });
        List<Map<String, @Nullable Object>> stored = Objects.requireNonNull(ownRows(
                "SELECT id::text AS id, kind, turn_id::text AS turn FROM conversation_entry WHERE workspace_id = ? ORDER BY seq",
                ws));
        for (var row : stored) {
            if (row.get("turn") != null) facts.putIfAbsent("turn", String.valueOf(row.get("turn")));
            put(row.get("turn") == null ? "entry" : "ownEntry", String.valueOf(row.get("id")));
        }
        call(HttpMethod.PUT, "/conversation/entries/${entry}/vote", "{'vote':'HELPFUL'}");
        JsonNode preview = call(HttpMethod.POST, "/support-shares/turns/${turn}/preview", "{'includeText':true}");
        text("textDigest", preview.path("textDigest").asString(""));
        text("instanceAdmin", Long.toString(instanceAdmin));
        call(
                HttpMethod.POST,
                "/support-shares/turns/${turn}",
                "{'includeText':true,'recipientAccountId':'%d','textDigest':'${textDigest}'}".formatted(instanceAdmin));
    }

    // --- Settings ---------------------------------------------------------------------------------------------------

    private void seedSettings() {
        // The review scope keeps its selection while it covers everything, so no other request is out of scope.
        long ws = Long.parseLong(fact("workspaceId"));
        jdbc.update(
                "UPDATE repository_to_monitor SET generated_paths = '[\"gen/**\"]' WHERE workspace_id = ? AND name_with_owner = ?",
                ws,
                fact("repo"));
        jdbc.update(
                "INSERT INTO review_scope_repository(workspace_id, repository_monitor_id, base_branches)"
                        + " SELECT workspace_id, id, '[\"main\"]'::jsonb FROM repository_to_monitor"
                        + " WHERE workspace_id = ? AND name_with_owner = ?",
                ws,
                fact("repo"));
        jdbc.update(
                "UPDATE membership SET review_selected = true WHERE workspace_id = ? AND account_id = ?",
                ws,
                Long.parseLong(fact("member")));
        call(HttpMethod.PUT, "/teams/${scmTeam}/labels/${label}", null);
        replica(() -> {
            jdbc.update(
                    "UPDATE config_audit_event SET actor_account_id = ? WHERE workspace_id = ? AND entity_type = 'TEAM_PROJECT'",
                    Long.parseLong(fact("member")),
                    Long.parseLong(fact("workspaceId")));
            jdbc.update(
                    "UPDATE account SET public_activity_visible = true WHERE id = ?", Long.parseLong(fact("member")));
        });
        JsonNode onboarding = call(HttpMethod.PUT, "/onboarding/settings", """
                {'enabled':true,'requiredConnectionIds':['${outlineConnection}'],'revision':0}""");
        text("onboardingRevision", onboarding.path("revision").asString("0"));
        call(
                HttpMethod.PUT,
                "/practice-repository",
                "{'repositoryItemId':'${repositoryItem}','directory':'amberlynx/practices'}");
    }

    // --- Calls and rows ---------------------------------------------------------------------------------------------

    /** Creates a record as the owner and keeps its id under {@code kind}. */
    private void create(String kind, String path, String body) {
        JsonNode created = call(HttpMethod.POST, path, body);
        put(kind, created.path("id").asString(""));
        createdVersion = created.path("etag").asString(created.path("version").asString(""));
    }

    private JsonNode call(HttpMethod method, String path, @Nullable String body) {
        String filled = "/workspaces/" + SLUG + fill(path);
        var request = client.method(method)
                .uri(filled)
                .headers(headers -> headers.setBearerAuth(token(owner)))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON);
        var result = (body == null ? request : request.bodyValue(fill(json(body))))
                .exchange()
                .expectBody(String.class)
                .returnResult();
        String answer = Objects.requireNonNullElse(result.getResponseBody(), "");
        if (!result.getStatus().is2xxSuccessful())
            throw new IllegalStateException("The seed could not create a record: %s %s %s %s"
                    .formatted(method, filled, result.getStatus().value(), answer));
        return answer.isEmpty() || !answer.startsWith("{") ? json.createObjectNode() : json.readTree(answer);
    }

    /** A JSON text written with single quotes, which a Java literal does not have to escape. */
    static String json(String text) {
        return text.contains("\"") ? text : text.replace('\'', '"');
    }

    /** Puts the first workspace's id of each named kind in {@code text}, and a new UUID for {@code ${new}}. */
    protected String fill(String text) {
        String filled = text;
        while (filled.contains("${new}"))
            filled = filled.replaceFirst("\\$\\{new}", UUID.randomUUID().toString());
        for (var known : texts.entrySet()) filled = filled.replace("${" + known.getKey() + "}", known.getValue());
        for (var fact : facts.entrySet()) filled = filled.replace("${" + fact.getKey() + "}", fact.getValue());
        return filled;
    }

    private void put(String kind, @Nullable Object value) {
        String id = Objects.toString(value, "");
        if (id.isEmpty()) throw new IllegalStateException("The seed made no " + kind);
        facts.put(kind, id);
    }

    private void text(String name, String value) {
        if (!RouteCases.TEXTS.contains(name)) throw new IllegalStateException("RouteCases.TEXTS lacks " + name);
        texts.put(name, value);
    }

    private String fact(String kind) {
        return Objects.requireNonNull(facts.get(kind), () -> "The seed has no " + kind);
    }

    private String id(String sql, Object... args) {
        List<String> ids = jdbc.query(sql, (row, number) -> row.getString(1), args);
        return ids.isEmpty() ? "" : ids.getFirst();
    }

    /** One row, with dummies in the required columns that the test does not care about and with an id of its own. */
    private void insert(String table, Map<String, Object> row) {
        var numbered = jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'public' AND table_name = ?"
                        + " AND column_name = 'id' AND data_type = 'bigint'",
                Long.class,
                table);
        if (Objects.equals(numbered, 1L)) row.putIfAbsent("id", ++rowIds);
        new SchemaRowSeeder(jdbc).insert(table, row);
    }

    private void replica(Runnable write) {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            write.run();
        });
    }

    /** A write to a table that shows each workspace only its own rows. */
    private void asJobOf(long workspace, Runnable write) {
        transactions.executeWithoutResult(status -> {
            ownerScope.ofWorkspaceJob(workspace);
            write.run();
        });
    }

    private @Nullable List<Map<String, @Nullable Object>> ownRows(String sql, Object... args) {
        return transactions.execute(status -> {
            ownerScope.ofJob(owner);
            return jdbc.queryForList(sql, args);
        });
    }

    private static Map<String, Object> row(Object... namesAndValues) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) row.put((String) namesAndValues[i], namesAndValues[i + 1]);
        return row;
    }
}
