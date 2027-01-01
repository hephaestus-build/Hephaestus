package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures.connected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ManualRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryExcludedFromWorkspacesException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeFilter;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestMapper;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.GitHubRepositoryIdentityLookup;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.GitHubRepositorySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.queries.ItemImports;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.operations.health.metrics.ProductFeedbackMetrics;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.RepositoryCheck;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.UpdateProductFeedbackDestinationsDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.event.RepositoryExcludedFromWorkspacesEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StubInstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.graphql.support.ResourceDocumentSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.json.JacksonJsonDecoder;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** Runs an org-wide installation that covers the private repository, and reads what each workspace still holds. */
@Import(CapturingMailTestConfiguration.class)
@TestPropertySource(properties = "hephaestus.email.from=noreply@hephaestus.test")
class PrivateDestinationOutOfWorkspacesIntegrationTest extends BaseIntegrationTest {
    private static final long INSTALLATION = 7714L;
    private static final long OTHER_INSTALLATION = 7715L;
    private static final String PUBLIC = "acme/product";
    private static final String PRIVATE = "acme/reports";
    private static final String NEXT_PRIVATE = "acme/reports-two";
    private static final long PUBLIC_ID = 8101L;
    private static final long PRIVATE_ID = 8102L;
    private static final long NEXT_PRIVATE_ID = 8103L;

    /** What each name leads to at GitHub, in lower case. A name that is not here leads nowhere. */
    private final Map<String, Long> gitHub = new HashMap<>();

    @MockitoBean
    private ProductFeedbackIssues issues;

    @MockitoBean
    private ProductFeedbackIssueUpdates updates;

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private DestinationService destinations;

    @Autowired
    private ProductFeedbackDestinationRepository destinationRows;

    @Autowired
    private WorkspaceRepositoryMonitorService monitors;

    @Autowired
    private InstallationRepositoryMonitors installationMonitors;

    @Autowired
    private ManualRepositoryMonitorService manualMonitors;

    @MockitoSpyBean
    private GitHubRepositoryIdentityLookup githubIdentities;

    @Autowired
    private StubInstallationRepositoryListing enumerator;

    @Autowired
    private RepositoryScopeFilter scopeFilter;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private SyncedWorkspaces syncedWorkspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectedRepositoryRepository monitorRows;

    @Autowired
    private ConnectedProjectRepository projects;

    @Autowired
    private RepositoryMonitors monitorQuery;

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private FeedbackService feedback;

    @Autowired
    private MyReportsService reports;

    @Autowired
    private FollowService follow;

    @Autowired
    private ProductFeedbackFilingRepository filings;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private ItemImports imports;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IssueActions actions;

    @Autowired
    private ReportIssues reportIssues;

    @Autowired
    private MeterRegistry meterRegistry;

    private Workspace workspace;
    private Workspace otherWorkspace;
    private long admin;

    @BeforeEach
    void orgWideInstallationsCoverEveryRepository() {
        databaseTestUtils.cleanDatabase();
        callServicesAsTheirCaller();
        enumerator.reset();
        if (providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty()) {
            providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com"));
        }
        admin = newAccount("An admin");
        when(issues.repository(anyString())).thenAnswer(call -> {
            String name = call.getArgument(0);
            boolean isPrivate = !PUBLIC.equals(name);
            return Optional.ofNullable(gitHub.get(name.toLowerCase(Locale.ROOT)))
                    .map(id -> new ProductFeedbackIssues.Repository(id, "node", name, INSTALLATION, isPrivate));
        });
        gitHub.putAll(Map.of(PUBLIC, PUBLIC_ID, PRIVATE, PRIVATE_ID, NEXT_PRIVATE, NEXT_PRIVATE_ID));
        workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(INSTALLATION, "acme")
                        .withSlug("acme"),
                INSTALLATION);
        otherWorkspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(OTHER_INSTALLATION, "acme-two")
                        .withSlug("acme-two"),
                OTHER_INSTALLATION);
        // A connection names its server once it is active. The fixture connections skip that step.
        for (var holder : List.of(workspace, otherWorkspace))
            WorkFixtures.registerServer(
                    holder.getId(), WorkFixtures.active(holder.getId(), new ItemKind(ItemKind.GITHUB_REPOSITORY)));
        enumerator.returns(List.of(
                repository(PUBLIC_ID, PUBLIC, false),
                repository(PRIVATE_ID, PRIVATE, true),
                repository(NEXT_PRIVATE_ID, NEXT_PRIVATE, true)));
        cover(workspace, INSTALLATION, null);
        cover(otherWorkspace, OTHER_INSTALLATION, null);
    }

    /** The repair selects its own organization. A direct call takes the place of a request, which brings one. */
    private void callServicesAsTheirCaller() {
        destinations = fixtureSql.asCaller(destinations);
        feedback = fixtureSql.asCaller(feedback);
        reports = fixtureSql.asCaller(reports);
        filings = fixtureSql.asCaller(filings);
        accounts = fixtureSql.asCaller(accounts);
        providers = fixtureSql.asCaller(providers);
        transactions = fixtureSql.asCaller(transactions);
        actions = fixtureSql.asCaller(actions);
        reportIssues = fixtureSql.asCaller(reportIssues);
    }

    /** The sync of an installation runs in its workspace. */
    private void cover(Workspace holder, long installation, @Nullable List<String> names) {
        in(
                holder,
                () -> installationMonitors.ensureAllInstallationRepositoriesCovered(
                        holder.getId(), WorkspaceTestFixtures.sourceId(holder.getId()), installation, names, true));
    }

    private <T> T in(Workspace holder, Supplier<T> work) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(Objects.requireNonNull(holder.getId()))
                        .call(work::get));
    }

    @AfterEach
    void clearConfiguredDestination() {
        destinationRows.deleteById(ProductFeedbackDestination.SINGLETON);
    }

    private static InstallationRepository repository(long id, String name, boolean isPrivate) {
        return new InstallationRepository(id, name, name.substring(name.indexOf('/') + 1), isPrivate);
    }

    private long newAccount(String name) {
        var account = new Account(name);
        account.setPrimaryEmail(UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        return Objects.requireNonNull(accounts.save(account).getId());
    }

    private long number(String sql, Object... arguments) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }

    private long repositoryId(long nativeId) {
        return number("SELECT id FROM github.repository WHERE native_id = ?", nativeId);
    }

    private long monitorsOf(String name) {
        return number("SELECT COUNT(*) FROM github.connected_repository WHERE LOWER(name_with_owner) = LOWER(?)", name);
    }

    /** What a workspace held of a repository before: an issue and its item with retained words. */
    private long heldIn(Workspace holder, long nativeId, long issueId) {
        long repository = repositoryId(nativeId);
        jdbc.update(
                "INSERT INTO github.issue(id, comments_count, is_locked, number, native_id, server_id, repository_id,"
                        + " title, body) SELECT ?, 0, false, 1, ?, server_id, id, 'A report', 'The words' FROM github.repository"
                        + " WHERE id = ? ON CONFLICT DO NOTHING",
                issueId,
                issueId,
                repository);
        long connection = WorkFixtures.active(holder.getId(), new ItemKind(ItemKind.GITHUB_REPOSITORY));
        var parent = StoredWorkFixtures.selectPlace(holder.getId(), connection, repository);
        long item = StoredWorkFixtures.selectWork(holder.getId(), parent.itemId(), issueId)
                .itemId();
        jdbc.update(
                "INSERT INTO item_event(id, workspace_id, item_id, name, occurred_at, found_by, item_version,"
                        + " evidence) VALUES (?, ?, ?, 'github.issue.opened', now(), 'WEBHOOK',"
                        + " 'v1', '{\"body\":\"The words\"}'::jsonb)",
                UUID.randomUUID(),
                holder.getId(),
                item);
        return item;
    }

    private long wordsOf(Workspace holder) {
        return number(
                "SELECT COUNT(*) FROM item_event WHERE workspace_id = ? AND evidence::text LIKE '%The words%'",
                holder.getId());
    }

    private void save(String privateRepository) {
        save(privateRepository, false);
    }

    private void save(String privateRepository, boolean acceptAnotherRepository) {
        destinations.update(
                new UpdateProductFeedbackDestinationsDTO(
                        PUBLIC, privateRepository, null, 50, false, false, acceptAnotherRepository),
                admin);
    }

    /** A destination that no withdrawal followed yet. Without an ID it is a row from before the ID was stored. */
    private void stored(@Nullable Long privateNativeId) {
        var destination = new ProductFeedbackDestination();
        destination.setPublicRepository(PUBLIC);
        destination.setPrivateRepository(PRIVATE, privateNativeId);
        destinationRows.save(destination);
    }

    private ProductFeedbackDestination destination() {
        return destinationRows.findById(ProductFeedbackDestination.SINGLETON).orElseThrow();
    }

    private void repair() {
        ScheduledLocks.free(jdbc, DestinationService.class, "keepPrivateRepositoryOutOfWorkspaces");
        destinations.keepPrivateRepositoryOutOfWorkspaces();
    }

    private static RepositoryExcludedFromWorkspacesEvent excluded(long nativeId) {
        return new RepositoryExcludedFromWorkspacesEvent(IntegrationKind.GITHUB, "https://github.com", nativeId);
    }

    @Test
    void shouldFindEveryWorkspaceThatMonitorsARepositoryInOneRead() {
        Workspace elsewhere = workspaces.save(WorkspaceTestFixtures.activeWorkspace("monitors-another-repository"));
        WorkspaceTestFixtures.connectGitHubApp(connections, elsewhere, 7716L);
        monitorRows.save(connectedRepository(elsewhere, PUBLIC, PUBLIC_ID));

        long serverId = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .map(IdentityProvider::getId)
                .orElseThrow();
        var found = statements.measure(() -> monitorQuery.workspacesMonitoring(serverId, PRIVATE_ID));

        assertThat(found.value())
                .isEqualTo(Stream.of(workspace.getId(), otherWorkspace.getId())
                        .sorted()
                        .toList());
        assertThat(found.sql())
                .filteredOn(sql -> sql.contains("connected_repository"))
                .hasSize(1);
    }

    @Test
    void savingThePrivateRepositoryEmptiesItFromEveryWorkspaceAndLeavesTheirOtherWork() {
        long item = heldIn(workspace, PRIVATE_ID, 91L);
        long otherItem = heldIn(otherWorkspace, PRIVATE_ID, 91L);
        long keptItem = heldIn(workspace, PUBLIC_ID, 92L);

        save(PRIVATE);

        assertThat(monitorsOf(PRIVATE)).isZero();
        assertThat(number("SELECT COUNT(*) FROM github.repository WHERE native_id = ?", PRIVATE_ID))
                .isZero();
        assertThat(number("SELECT COUNT(*) FROM github.issue WHERE id = 91")).isZero();
        assertThat(wordsOf(otherWorkspace)).isZero();
        assertThat(number("SELECT COUNT(*) FROM item WHERE id IN (?, ?) AND removed_at IS NOT NULL", item, otherItem))
                .isEqualTo(2);
        assertThat(number(
                        "SELECT COUNT(*) FROM item_event WHERE item_id IN (?, ?) AND evidence::text LIKE '%The words%'",
                        item, otherItem))
                .isZero();

        assertThat(monitorsOf(PUBLIC)).isEqualTo(2);
        assertThat(wordsOf(workspace)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT removed_at IS NULL FROM item WHERE id = ?", Boolean.class, keptItem))
                .isTrue();
        assertThat(number(
                        "SELECT COUNT(*) FROM item_event WHERE item_id = ? AND evidence::text LIKE '%The words%'",
                        keptItem))
                .isEqualTo(1);
    }

    @Test
    @Timeout(60)
    void aWorkspaceThatCannotBeEmptiedIsCountedAndTheOtherWorkspaceStillEmpties() throws Exception {
        long otherItem = heldIn(otherWorkspace, PRIVATE_ID, 91L);
        long keptMonitor = monitorOf(workspace, PRIVATE);
        long otherMonitor = monitorOf(otherWorkspace, PRIVATE);
        double before = notWithdrawn();
        // Another transaction holds the workspace's row, so each withdrawal step that locks it waits out the 5 s lock
        // bound of WorkspaceRepository.findByIdForUpdate and fails. The timeout stops a hang if that bound is lost.
        try (var holder = Objects.requireNonNull(
                        PostgreSQLTestContainer.ownerJdbc().getDataSource())
                .getConnection()) {
            holder.setAutoCommit(false);
            try (var lock = holder.prepareStatement("SELECT id FROM workspace WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, workspace.getId());
                lock.executeQuery().close();
            }
            save(PRIVATE);
            holder.rollback();
        }

        assertThat(notWithdrawn()).isEqualTo(before + 1);
        assertThat(monitorRows.findById(keptMonitor)).isPresent();
        assertThat(monitorRows.findById(otherMonitor)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT removed_at IS NOT NULL FROM item WHERE id = ?", Boolean.class, otherItem))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM item_event WHERE item_id = ? AND evidence::text LIKE '%The words%')",
                        Boolean.class, otherItem))
                .isFalse();
        assertThat(destination().getPrivateRepository()).isEqualTo(PRIVATE);
    }

    private long monitorOf(Workspace holder, String name) {
        return number(
                "SELECT id FROM github.connected_repository WHERE workspace_id = ? AND name_with_owner = ?",
                holder.getId(),
                name);
    }

    private double notWithdrawn() {
        return alertCount("not_withdrawn");
    }

    /** The one counter that an alert on the private repository reads, found by its exact tags. */
    private double alertCount(String outcome) {
        return meterRegistry
                .get(ProductFeedbackMetrics.STEPS)
                .tags("step", "private_repository", "outcome", outcome)
                .counter()
                .count();
    }

    @UnboundEntryPoint
    @Test
    void theRepairFillsInAMissingIdAndTakesTheRepositoryOut() {
        heldIn(workspace, PRIVATE_ID, 91L);
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", otherWorkspace.getId());
        stored(null);
        double before = notWithdrawn();

        repair();
        repair();

        assertThat(destination().getPrivateRepositoryNativeId()).isEqualTo(PRIVATE_ID);
        assertThat(notWithdrawn()).isEqualTo(before);
        assertThat(monitorsOf(PRIVATE)).isZero();
        assertThat(wordsOf(workspace)).isZero();
        assertThat(monitorsOf(PUBLIC)).isEqualTo(2);
    }

    @UnboundEntryPoint
    @Test
    void theRepairTakesNothingOutAndIsCountedWhileTheIdIsNotKnown() {
        heldIn(workspace, PRIVATE_ID, 91L);
        stored(null);
        gitHub.remove(PRIVATE);
        double before = notWithdrawn();

        repair();

        assertThat(notWithdrawn()).isEqualTo(before + 1);
        assertThat(destination().getPrivateRepositoryNativeId()).isNull();
        assertThat(monitorsOf(PRIVATE)).isEqualTo(2);
        assertThat(wordsOf(workspace)).isOne();
        // It stays closed under its name until then.
        assertThat(scopeFilter.isRepositoryAllowed(PRIVATE, PRIVATE_ID)).isFalse();
    }

    @UnboundEntryPoint
    @Test
    void aStoredIdStaysUntilAnAdminAcceptsTheRepositoryThatTookTheName() {
        stored(PRIVATE_ID);
        gitHub.put(PRIVATE, 8199L);
        double before = alertCount("another_repository");

        repair();

        assertThat(alertCount("another_repository")).isEqualTo(before + 1);
        assertThat(destination().getPrivateRepositoryNativeId()).isEqualTo(PRIVATE_ID);
        assertThat(destinations.get().privateCheck()).isEqualTo(RepositoryCheck.ANOTHER_REPOSITORY);
        assertThat(monitorsOf(PRIVATE)).isZero();

        // A save of another field, such as the pause, sends the same name.
        save(PRIVATE);

        assertThat(destination().getPrivateRepositoryNativeId()).isEqualTo(PRIVATE_ID);
        assertThat(destinations.get().privateCheck()).isEqualTo(RepositoryCheck.ANOTHER_REPOSITORY);
        assertThat(scopeFilter.isRepositoryAllowed("acme/renamed", PRIVATE_ID)).isFalse();

        save(PRIVATE, true);

        assertThat(destination().getPrivateRepositoryNativeId()).isEqualTo(8199L);
        assertThat(destinations.get().privateCheck()).isEqualTo(RepositoryCheck.INSTALLED);
        // The name did not change, so only the ID shows in the audit what the admin accepted.
        assertThat(jdbc.queryForList(
                        "SELECT details::jsonb ->> 'privateRepositoryNativeId' FROM auth_event WHERE acting_account_id = ?"
                                + " AND event_type = 'PRODUCT_FEEDBACK_DESTINATIONS_CHANGED' ORDER BY occurred_at",
                        String.class,
                        admin))
                .containsExactly(String.valueOf(PRIVATE_ID), "8199");
    }

    @Test
    void aDisconnectedGitHubWorkspaceGivesItUpToo() {
        heldIn(workspace, PRIVATE_ID, 91L);
        assertThat(jdbc.update(
                        "UPDATE connection SET state = 'DISCONNECTED' WHERE workspace_id = ?", workspace.getId()))
                .isOne();

        save(PRIVATE);

        assertThat(monitorsOf(PRIVATE)).isZero();
        assertThat(wordsOf(workspace)).isZero();
    }

    @UnboundEntryPoint
    @Test
    void aRenamedPrivateRepositoryStaysOutAndAnotherOneUnderItsOldNameStaysIn() {
        save(PRIVATE);
        jdbc.update(
                "UPDATE github.connected_repository SET name_with_owner = ? WHERE native_id = ?", PRIVATE, PUBLIC_ID);
        enumerator.returns(
                List.of(repository(PRIVATE_ID, "acme/renamed", true), repository(PUBLIC_ID, PRIVATE, false)));

        cover(workspace, INSTALLATION, null);
        repair();

        assertThat(monitorsOf("acme/renamed")).isZero();
        assertThat(number(
                        "SELECT COUNT(*) FROM github.connected_repository WHERE native_id = ? AND name_with_owner = ?",
                        PUBLIC_ID,
                        PRIVATE))
                .isEqualTo(2);
        assertThat(scopeFilter.isRepositoryAllowed("acme/renamed", PRIVATE_ID)).isFalse();
        assertThat(scopeFilter.isRepositoryAllowed(PRIVATE, PUBLIC_ID)).isTrue();
    }

    @Test
    void enumerationAddsNoNewRepositoryUnderTheNameOfThePrivateOne() {
        save(PRIVATE);
        long another = 8198L;
        enumerator.returns(List.of(repository(PUBLIC_ID, PUBLIC, false), repository(another, PRIVATE, true)));

        cover(workspace, INSTALLATION, null);

        assertThat(number("SELECT COUNT(*) FROM github.connected_repository WHERE native_id = ?", another))
                .isZero();
    }

    @Test
    void aMonitoredRepositoryThatTakesThePrivateNameLeavesTheSyncWhileTheIdIsNotKnown() {
        jdbc.update(
                "UPDATE github.connected_repository SET name_with_owner = 'acme/old-reports'"
                        + " WHERE workspace_id = ? AND native_id = ?",
                workspace.getId(),
                PRIVATE_ID);
        stored(null);

        cover(workspace, INSTALLATION, null);

        assertThat(number(
                        "SELECT COUNT(*) FROM github.connected_repository WHERE workspace_id = ? AND native_id = ?"
                                + " AND name_with_owner = ?",
                        workspace.getId(),
                        PRIVATE_ID,
                        PRIVATE))
                .isOne();
        var synced = syncTargets.getSyncTargetsForScope(workspace.getId(), IntegrationKind.GITHUB).stream()
                .map(target -> target.nativeId())
                .toList();
        assertThat(synced).contains(PUBLIC_ID).doesNotContain(PRIVATE_ID);
    }

    /** Every number that a repair must leave alone once the repository is out. */
    private List<Long> rowCounts() {
        return List.of(
                monitorsOf(PRIVATE),
                monitorsOf(PUBLIC),
                wordsOf(workspace),
                wordsOf(otherWorkspace),
                number("SELECT COUNT(*) FROM github.repository"),
                number("SELECT COUNT(*) FROM github.issue"),
                number("SELECT COUNT(*) FROM item WHERE removed_at IS NULL"),
                number("SELECT COUNT(*) FROM item_event"));
    }

    @UnboundEntryPoint
    @Test
    void aRepairRunAfterTheFirstChangesNoRow() {
        heldIn(workspace, PRIVATE_ID, 91L);
        heldIn(workspace, PUBLIC_ID, 92L);
        save(PRIVATE);
        var after = rowCounts();

        repair();
        repair();

        assertThat(rowCounts()).isEqualTo(after);
    }

    @Test
    void shouldRemoveTheWorkAtOnceWhenTheInstallationLosesTheRepository() {
        long item = heldIn(workspace, PRIVATE_ID, 91L);
        monitors.removeRepositoryMonitorsForInstallation(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                INSTALLATION,
                List.of(new RepositoryRemoval(PRIVATE_ID, PRIVATE)));
        // Unlike a GitLab Stop, a repository that leaves the installation takes its work and evidence with it.
        assertThat(number(
                        "SELECT COUNT(*) FROM github.connected_repository WHERE workspace_id = ? AND native_id = ?",
                        workspace.getId(),
                        PRIVATE_ID))
                .isZero();
        assertThat(wordsOf(workspace)).isZero();
        assertThat(jdbc.queryForObject("SELECT removed_at IS NOT NULL FROM item WHERE id = ?", Boolean.class, item))
                .isTrue();

        save(PRIVATE);

        assertThat(wordsOf(workspace)).isZero();
        assertThat(jdbc.queryForObject("SELECT removed_at IS NOT NULL FROM item WHERE id = ?", Boolean.class, item))
                .isTrue();
        assertThat(number(
                        "SELECT COUNT(*) FROM item_event WHERE item_id = ? AND evidence::text LIKE '%The words%'",
                        item))
                .isZero();
        assertThat(monitorsOf(PRIVATE)).isZero();
        // The repair's scheduler lock would skip a run in the next test, so the event is published directly.
        var after = rowCounts();
        events.publishEvent(excluded(PRIVATE_ID));
        assertThat(rowCounts()).isEqualTo(after);
    }

    @Test
    void shouldRemoveTheWholeSelectionWhenWithdrawingItsParent() {
        long item = heldIn(workspace, PRIVATE_ID, 91L);
        long connection = WorkFixtures.active(workspace.getId(), new ItemKind(ItemKind.GITHUB_REPOSITORY));
        long root = number(
                "SELECT parent_item_id FROM item_connection WHERE workspace_id=? AND connection_id=? AND item_id=?",
                workspace.getId(),
                connection,
                item);
        boolean withdrawn = in(
                workspace,
                () -> Objects.requireNonNull(transactions.execute(status -> imports.withdraw(
                        connections.findById(connection).orElseThrow().toRef(), root))));
        assertThat(withdrawn).isTrue();
        assertThat(number(
                        "SELECT COUNT(*) FROM item_connection WHERE workspace_id=? AND connection_id=? AND item_id=?",
                        workspace.getId(),
                        connection,
                        item))
                .isZero();

        save(PRIVATE);

        assertThat(jdbc.queryForObject("SELECT removed_at IS NOT NULL FROM item WHERE id = ?", Boolean.class, item))
                .isTrue();
        assertThat(number(
                        "SELECT COUNT(*) FROM item_event WHERE item_id = ? AND evidence::text LIKE '%The words%'",
                        item))
                .isZero();
    }

    @UnboundEntryPoint
    @Test
    void aFiledReportKeepsItsFilingItsViewAndItsFollowUpWhenTheMirrorRowsGo() {
        long reporter = newAccount("A reporter");
        var destination = new ProductFeedbackDestination();
        destination.setPublicRepository(PUBLIC);
        destinationRows.save(destination);
        UUID report = feedback.add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "The list jumps", null, false),
                        reporter,
                        null,
                        false)
                .id();
        jdbc.update(
                "UPDATE product_feedback_filing SET state = 'HANDED_OVER', issue_open = true, route = 'PRIVATE', repository = ?,"
                        + " repository_id = 1, repository_node_id = 'node', followed_at = NULL"
                        + " WHERE feedback_id = ?",
                PRIVATE,
                report);
        var place = IssuePlace.in(new ProductFeedbackIssues.Repository(1, "node", PRIVATE, 7, true), Instant.now());
        var issue = new ProductFeedbackIssues.Issue(91, "I_91", "https://github.com/" + PRIVATE + "/issues/91");
        new IssueRows(jdbc, actions, reportIssues, transactions)
                .filed(report, IssueActionKeys.key(report), place.at(issue), reporter);
        heldIn(workspace, PRIVATE_ID, 91L);
        when(updates.states(any()))
                .thenReturn(List.of(new ProductFeedbackIssues.IssueState("I_91", false, "completed", List.of(), null)));

        save(PRIVATE);
        assertThat(number("SELECT COUNT(*) FROM github.issue WHERE id = 91")).isZero();
        ScheduledLocks.free(jdbc, FollowService.class, "followDue");
        follow.followDue();

        var seen = reports.mine(reporter, false).stream()
                .filter(candidate -> candidate.id().equals(report))
                .findFirst()
                .orElseThrow();
        assertThat(seen.message()).isEqualTo("The list jumps");
        assertThat(seen.issueClosedAs()).isEqualTo("completed");
        assertThat(filings.findById(report).orElseThrow().getState()).isEqualTo(FilingState.HANDED_OVER);
    }

    @Test
    void anOrgWideInstallationNeverBringsItBackAndARepositoryInAnyCaseCounts() {
        save("ACME/Reports");

        cover(workspace, INSTALLATION, List.of(PRIVATE));

        assertThat(monitorsOf(PRIVATE)).isZero();
        assertThat(number("SELECT COUNT(*) FROM github.repository WHERE native_id = ?", PRIVATE_ID))
                .isZero();
    }

    @Test
    void aMonitorThatEnumerationFindsFirstLeavesWithItsHistory() {
        heldIn(workspace, PRIVATE_ID, 91L);
        stored(PRIVATE_ID);

        cover(workspace, INSTALLATION, null);

        assertThat(number(
                        "SELECT COUNT(*) FROM github.connected_repository WHERE workspace_id = ? AND name_with_owner = ?",
                        workspace.getId(),
                        PRIVATE))
                .isZero();
        assertThat(wordsOf(workspace)).isZero();
    }

    @Test
    void enumerationWithdrawsARenamedPrivateRepositoryWithItsHistory() {
        long item = heldIn(workspace, PRIVATE_ID, 91L);
        long repository = repositoryId(PRIVATE_ID);
        long parent = number(
                "SELECT parent_item_id FROM item_connection WHERE workspace_id=? AND item_id=?",
                workspace.getId(),
                item);
        jdbc.update(
                "UPDATE github.connected_repository SET name_with_owner = 'acme/old-reports'"
                        + " WHERE workspace_id = ? AND native_id = ?",
                workspace.getId(),
                PRIVATE_ID);
        stored(PRIVATE_ID);

        cover(workspace, INSTALLATION, List.of("acme/old-reports"));

        assertThat(monitorsOf("acme/old-reports")).isZero();
        assertThat(number("SELECT COUNT(*) FROM item WHERE id=? AND removed_at IS NOT NULL", parent))
                .isOne();
        assertThat(wordsOf(workspace)).isZero();
        assertThat(number("SELECT COUNT(*) FROM item WHERE id = ? AND removed_at IS NOT NULL", item))
                .isEqualTo(1);
        assertThat(number(
                        "SELECT COUNT(*) FROM item_event WHERE item_id = ? AND evidence::text LIKE '%The words%'",
                        item))
                .isZero();

        // The mirror stays while another workspace monitors the repository, and goes with the last one.
        assertThat(number("SELECT COUNT(*) FROM github.repository WHERE id=?", repository))
                .isOne();
        cover(otherWorkspace, OTHER_INSTALLATION, null);
        assertThat(number("SELECT COUNT(*) FROM github.repository WHERE id=?", repository))
                .isZero();
    }

    @UnboundEntryPoint
    @Test
    void repositorySyncStoresNothingOfARenamedPrivateRepositoryAndTheRepairTakesItOut() {
        long item = heldIn(workspace, PRIVATE_ID, 91L);
        jdbc.update(
                "UPDATE github.repository SET name_with_owner = 'acme/old-reports' WHERE native_id = ?", PRIVATE_ID);
        jdbc.update(
                "UPDATE github.connected_repository SET name_with_owner = 'acme/old-reports'"
                        + " WHERE workspace_id = ? AND native_id = ?",
                workspace.getId(),
                PRIVATE_ID);
        stored(PRIVATE_ID);
        var clients = mock(GitHubGraphQlClientProvider.class);
        var webClient = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, "application/json")
                        .body("""
                                {"data":{"repository":{"databaseId":8102,"name":"reports",
                                "nameWithOwner":"acme/reports"}}}
                                """)
                        .build()))
                .build();
        when(clients.forScope(eq(workspace.getId()), any()))
                .thenReturn(HttpGraphQlClient.builder(webClient)
                        .codecConfigurer(codecs -> {
                            var mapper = GitHubGraphQlTestMapper.create();
                            codecs.customCodecs().register(new JacksonJsonEncoder(mapper));
                            codecs.customCodecs().register(new JacksonJsonDecoder(mapper));
                        })
                        .documentSource(new ResourceDocumentSource(new ClassPathResource("graphql/github/operations/")))
                        .build());
        var timeout = Duration.ofSeconds(2);
        var properties = new GitHubSyncProperties(timeout, timeout, timeout, Duration.ZERO, Duration.ofMinutes(5), 10);
        var service = new GitHubRepositorySyncService(
                clients,
                observations,
                organizations,
                properties,
                new GitHubExceptionClassifier(new SimpleMeterRegistry()),
                mock(GitHubGraphQlSyncCoordinator.class),
                mock(GitHubCalls.class),
                SourceWritesFixture.over(transactions),
                List.of(scopeFilter),
                List.of(syncTargets));
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow();

        long serverId = Objects.requireNonNull(provider.getId());
        var synced = in(workspace, () -> {
            var read = observations
                    .capture(workspace.getId(), serverId, WorkspaceTestFixtures.sourceId(workspace.getId()), null)
                    .forRepository(PRIVATE_ID);
            return service.syncRepository(workspace.getId(), "acme/old-reports", serverId, PRIVATE_ID, read);
        });
        assertThat(synced).isEmpty();
        assertThat(number(
                        "SELECT COUNT(*) FROM github.repository WHERE native_id = ? AND name_with_owner = 'acme/old-reports'",
                        PRIVATE_ID))
                .isOne();

        repair();

        assertThat(monitorsOf("acme/old-reports")).isZero();
        assertThat(monitorsOf(PRIVATE)).isZero();
        assertThat(wordsOf(workspace)).isZero();
        assertThat(number("SELECT COUNT(*) FROM item WHERE id = ? AND removed_at IS NOT NULL", item))
                .isEqualTo(1);
        assertThat(number(
                        "SELECT COUNT(*) FROM item_event WHERE item_id = ? AND evidence::text LIKE '%The words%'",
                        item))
                .isZero();
    }

    @Test
    void theWebhookFilterRefusesIt() {
        save(PRIVATE);

        assertThat(scopeFilter.isRepositoryAllowed(PRIVATE, PRIVATE_ID)).isFalse();
        assertThat(scopeFilter.isRepositoryAllowed(PUBLIC, PUBLIC_ID)).isTrue();
    }

    @Test
    void aManualAddIsRefusedInWordsThatDoNotSayWhatTheRepositoryHolds() {
        save(PRIVATE);

        var team =
                syncedWorkspaces.find(Objects.requireNonNull(workspace.getId())).orElseThrow();
        assertThatThrownBy(() -> manualMonitors.add(team, WorkspaceTestFixtures.sourceId(team.id()), PRIVATE, null))
                .isInstanceOfSatisfying(RepositoryExcludedFromWorkspacesException.class, refused -> {
                    assertThat(refused.getBody().getDetail()).contains("out of workspaces");
                    assertThat(refused.getBody().getDetail()).doesNotContainIgnoringCase("feedback");
                });
        assertThat(monitorsOf(PRIVATE)).isZero();
    }

    @Test
    void aManualAddUnderANewNameIsRefusedByTheId() {
        save(PRIVATE);
        var manual = manualWorkspace();
        doReturn(Optional.of(new RepositoryIdentity(PRIVATE_ID, "acme/renamed")))
                .when(githubIdentities)
                .resolve(eq(manual.id()), any(), eq("acme/renamed"));

        assertThatThrownBy(() ->
                        manualMonitors.add(manual, WorkspaceTestFixtures.sourceId(manual.id()), "acme/renamed", null))
                .isInstanceOf(RepositoryExcludedFromWorkspacesException.class);
        assertThat(number("SELECT COUNT(*) FROM github.connected_repository WHERE workspace_id=?", manual.id()))
                .isZero();
    }

    private SyncedWorkspace manualWorkspace() {
        Workspace manual = workspaces.save(WorkspaceTestFixtures.activeWorkspace("manual-private"));
        var connection = new Connection(manual.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connections.save(connection);
        return syncedWorkspaces.find(Objects.requireNonNull(manual.getId())).orElseThrow();
    }

    @Test
    void shouldRefuseAManualAddWhenTheDestinationChangesDuringItsLookup() {
        var manual = manualWorkspace();
        doAnswer(call -> {
                    save(PRIVATE);
                    return Optional.of(new RepositoryIdentity(PRIVATE_ID, PRIVATE));
                })
                .when(githubIdentities)
                .resolve(eq(manual.id()), any(), eq(PRIVATE));

        assertThatThrownBy(() -> manualMonitors.add(manual, WorkspaceTestFixtures.sourceId(manual.id()), PRIVATE, null))
                .isInstanceOf(RepositoryExcludedFromWorkspacesException.class);
        assertThat(number("SELECT COUNT(*) FROM github.connected_repository WHERE workspace_id=?", manual.id()))
                .isZero();
        assertThat(destination().getPrivateRepository()).isEqualTo(PRIVATE);
    }

    @Test
    void shouldWithdrawOnlyAfterTheExclusionEventCommits() {
        long item = heldIn(workspace, PRIVATE_ID, 91L);
        stored(PRIVATE_ID);
        transactions.executeWithoutResult(status -> {
            events.publishEvent(excluded(PRIVATE_ID));
            assertThat(monitorsOf(PRIVATE)).isEqualTo(2);
            status.setRollbackOnly();
        });
        assertThat(monitorsOf(PRIVATE)).isEqualTo(2);
        assertThat(wordsOf(workspace)).isOne();
        assertThat(number("SELECT COUNT(*) FROM item WHERE id=? AND removed_at IS NULL", item))
                .isOne();

        transactions.executeWithoutResult(status -> {
            events.publishEvent(excluded(PRIVATE_ID));
            assertThat(monitorsOf(PRIVATE)).isEqualTo(2);
        });

        assertThat(monitorsOf(PRIVATE)).isZero();
        assertThat(wordsOf(workspace)).isZero();
        assertThat(number("SELECT COUNT(*) FROM item WHERE id=? AND removed_at IS NOT NULL", item))
                .isOne();
    }

    @Test
    void aReplacedPrivateRepositoryCanBeMonitoredAgainAndTheNewOneLeaves() {
        save(PRIVATE);

        save(NEXT_PRIVATE);
        cover(workspace, INSTALLATION, null);

        assertThat(destination().getPrivateRepository()).isEqualTo(NEXT_PRIVATE);
        assertThat(destination().getPrivateRepositoryNativeId()).isEqualTo(NEXT_PRIVATE_ID);
        assertThat(scopeFilter.isRepositoryAllowed(PRIVATE, PRIVATE_ID)).isTrue();
        assertThat(monitorsOf(PRIVATE)).isEqualTo(1);
        assertThat(monitorsOf(NEXT_PRIVATE)).isZero();
    }

    @Test
    void anUninstalledGitLabConnectionDoesNotKeepAGitHubMonitor() {
        var leftover = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.org", 42L, null));
        ReflectionTestUtils.setField(leftover, "state", ConnectionState.DISCONNECTED);
        connections.save(leftover);

        save(PRIVATE);

        assertThat(number(
                        "SELECT COUNT(*) FROM github.connected_repository WHERE workspace_id = ? AND name_with_owner = ?",
                        workspace.getId(),
                        PRIVATE))
                .isZero();
    }

    @Test
    void aStaleWithdrawalLeavesARepositoryThatIsNoLongerTheDestination() {
        save(PRIVATE);
        save(NEXT_PRIVATE);
        cover(workspace, INSTALLATION, null);
        assertThat(monitorsOf(PRIVATE)).isEqualTo(1);

        // A repair that read the old destination before the replacement, and runs after it.
        events.publishEvent(excluded(PRIVATE_ID));

        assertThat(monitorsOf(PRIVATE)).isEqualTo(1);
    }

    @Test
    void aMonitorUnderAnEarlierNameLeavesByItsId() {
        // The name the repository had before a rename that no event reported.
        jdbc.update(
                "UPDATE github.connected_repository SET name_with_owner = 'acme/old-reports' WHERE workspace_id = ?"
                        + " AND name_with_owner = ?",
                workspace.getId(),
                PRIVATE);

        save(PRIVATE);

        assertThat(monitorsOf("acme/old-reports")).isZero();
    }

    @Test
    void aGitLabProjectWithTheSamePathAndIdStaysWithItsWorkspace() {
        var gitLab = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace("acme"),
                "https://gitlab.example.org");
        projects.save(connected(gitLab.getId(), WorkspaceTestFixtures.sourceId(gitLab.getId()), PRIVATE, PRIVATE_ID));

        save(PRIVATE);

        assertThat(syncTargets.getSyncTargetsForScope(gitLab.getId(), IntegrationKind.GITLAB))
                .isNotEmpty();
        assertThat(number("SELECT COUNT(*) FROM gitlab.connected_project WHERE workspace_id = ?", gitLab.getId()))
                .isEqualTo(1);
        assertThat(monitorsOf(PRIVATE)).as("the GitHub repository").isZero();
    }
}
