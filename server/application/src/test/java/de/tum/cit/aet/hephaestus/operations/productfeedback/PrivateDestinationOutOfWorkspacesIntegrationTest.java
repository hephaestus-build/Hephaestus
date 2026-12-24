package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.RowTrigger;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.operations.metrics.ProductFeedbackMetrics;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.RepositoryCheck;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.UpdateProductFeedbackDestinationsDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.StubInstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlTestMapper;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.GitHubRepositoryIdentityLookup;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.GitHubRepositorySyncService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ManualRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryExcludedFromWorkspacesException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryExcludedFromWorkspacesEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryScopeFilter;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.graphql.support.ResourceDocumentSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.json.JacksonJsonDecoder;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** Runs an org-wide installation that covers the private repository, and reads what each workspace still holds. */
@ResourceLock(AbstractProductFeedbackFilingIntegrationTest.DESTINATION)
class PrivateDestinationOutOfWorkspacesIntegrationTest extends BaseIntegrationTest {
    private final long installation = Unique.id();
    private final long otherInstallation = Unique.id();

    /** Every installation of this test. A test beside this one asks for its own installation. */
    private final Set<Long> installations = ConcurrentHashMap.newKeySet();

    private final String owner = Unique.name("acme");
    private final String publicName = owner + "/product";
    private final String privateName = owner + "/reports";
    private final String nextPrivateName = owner + "/reports-two";
    /** The private repository after a rename. */
    private final String renamed = owner + "/renamed";

    /** The private repository before a rename. */
    private final String oldName = owner + "/old-reports";

    private final long publicId = Unique.gitHubId();
    private final long privateId = Unique.gitHubId();
    private final long nextPrivateId = Unique.gitHubId();
    private final long issue = Unique.id();
    private final long keptIssue = Unique.id();

    /** What each name leads to at GitHub, in lower case. A name that is not here leads nowhere. */
    private final Map<String, Long> gitHub = new HashMap<>();

    @Autowired
    private ProductFeedbackIssues issues;

    @Autowired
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
    private ManualRepositoryMonitorService manualMonitors;

    @OwnSpy
    private GitHubRepositoryIdentityLookup githubIdentities;

    @Autowired
    private StubInstallationRepositoryListing enumerator;

    @Autowired
    private RepositoryScopeFilter scopeFilter;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RepositoryToMonitorRepository monitorRows;

    @Autowired
    private RepositoryMonitorQuery monitorQuery;

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private RepositorySyncTargets syncTargets;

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
    private TransactionTemplate transactions;

    @Autowired
    private MeterRegistry meterRegistry;

    private Workspace workspace;
    private Workspace otherWorkspace;
    private long admin;

    @BeforeEach
    void orgWideInstallationsCoverEveryRepository() {
        destinationRows.deleteById(ProductFeedbackDestination.SINGLETON);
        reset(issues, updates);
        IdentityProviderFixtures.gitHub(providers);
        admin = newAccount("An admin");
        when(issues.repository(anyString())).thenAnswer(call -> {
            String name = call.getArgument(0);
            boolean isPrivate = !publicName.equals(name);
            return Optional.ofNullable(gitHub.get(name.toLowerCase(Locale.ROOT)))
                    .map(id -> new ProductFeedbackIssues.Repository(id, "node", name, installation, isPrivate));
        });
        gitHub.putAll(Map.of(publicName, publicId, privateName, privateId, nextPrivateName, nextPrivateId));
        gitHubLists(
                repository(publicId, publicName, false),
                repository(privateId, privateName, true),
                repository(nextPrivateId, nextPrivateName, true));
        workspace = covered(installation, owner);
        otherWorkspace = covered(otherInstallation, owner + "-two");
    }

    /** A workspace whose org-wide installation covers every repository that GitHub lists. */
    private Workspace covered(long itsInstallation, String login) {
        installations.add(itsInstallation);
        var covered = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(itsInstallation, login),
                itsInstallation);
        monitors.ensureAllInstallationRepositoriesCovered(itsInstallation, null, true);
        return covered;
    }

    @AfterEach
    void clearConfiguredDestination() {
        destinationRows.deleteById(ProductFeedbackDestination.SINGLETON);
        enumerator.reset();
    }

    /** What every installation of this test covers. */
    private void gitHubLists(InstallationRepository... repositories) {
        var covered = List.of(repositories);
        enumerator.answers(asked -> installations.contains(asked) ? covered : List.of());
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
        return number("SELECT id FROM repository WHERE native_id = ?", nativeId);
    }

    private long monitorsOf(String name) {
        return number("SELECT COUNT(*) FROM repository_to_monitor WHERE LOWER(name_with_owner) = LOWER(?)", name);
    }

    private long monitorsOf(Workspace holder, long nativeId) {
        return number(
                "SELECT COUNT(*) FROM repository_to_monitor WHERE workspace_id = ? AND native_id = ?",
                holder.getId(),
                nativeId);
    }

    private boolean removed(long item) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT removed_at IS NOT NULL FROM item WHERE id = ?", Boolean.class, item));
    }

    private long wordsOf(long item) {
        return number("SELECT COUNT(*) FROM item_event WHERE item_id = ? AND evidence::text LIKE '%The words%'", item);
    }

    /** Stopping keeps the history; only the repository item goes. */
    private void stopMonitoring(Workspace holder, long itsInstallation) {
        monitors.removeRepositoryMonitorsForInstallation(
                itsInstallation, List.of(new RepositoryRemoval(privateId, privateName)));
        assertThat(monitorsOf(holder, privateId)).isZero();
    }

    /** What a workspace held of a repository before: an issue, its item with retained words, and Activity. */
    private long heldIn(Workspace holder, long nativeId, long issueId) {
        long repository = repositoryId(nativeId);
        jdbc.update(
                "INSERT INTO issue(id, issue_type, comments_count, is_locked, number, native_id, provider_id, repository_id,"
                        + " title, body) SELECT ?, 'ISSUE', 0, false, 1, ?, provider_id, id, 'A report', 'The words' FROM repository"
                        + " WHERE id = ? ON CONFLICT DO NOTHING",
                issueId,
                issueId,
                repository);
        long parent = number(
                "SELECT id FROM item WHERE workspace_id = ? AND kind = 'scm.repository' AND source_id = ?",
                holder.getId(),
                repository);
        // A workspace that starts to monitor the repository after the issue was stored has already indexed it.
        long item = number(
                "INSERT INTO item(workspace_id, kind, parent_id, source_id, created_at) VALUES (?, 'scm.issue', ?, ?, now())"
                        + " ON CONFLICT (workspace_id, kind, source_id) WHERE source_id IS NOT NULL"
                        + " DO UPDATE SET removed_at = NULL RETURNING id",
                holder.getId(),
                parent,
                issueId);
        jdbc.update(
                "INSERT INTO item_event(id, workspace_id, item_id, name, occurred_at, found_by, decided_at, item_version,"
                        + " evidence, evidence_expires_at) VALUES (?, ?, ?, 'scm.issue.opened', now(), 'WEBHOOK', now(),"
                        + " 'v1', '{\"body\":\"The words\"}'::jsonb, now() + interval '1 day')",
                UUID.randomUUID(),
                holder.getId(),
                item);
        jdbc.update(
                "INSERT INTO activity_event(id, event_key, event_type, occurred_at, workspace_id, repository_id, ingested_at)"
                        + " VALUES (?, ?, 'ISSUE_CREATED', now(), ?, ?, now())",
                UUID.randomUUID(),
                "issue:" + issueId + ":" + holder.getId(),
                holder.getId(),
                repository);
        return item;
    }

    private long activityOf(Workspace holder) {
        return number("SELECT COUNT(*) FROM activity_event WHERE workspace_id = ?", holder.getId());
    }

    private void save(String privateRepository) {
        save(privateRepository, false);
    }

    private void save(String privateRepository, boolean acceptAnotherRepository) {
        destinations.update(
                new UpdateProductFeedbackDestinationsDTO(
                        publicName, privateRepository, null, 50, false, false, acceptAnotherRepository),
                admin);
    }

    /** A destination that no withdrawal followed yet. Without an ID it is a row from before the ID was stored. */
    private void stored(@Nullable Long privateNativeId) {
        var destination = destinationRows
                .findById(ProductFeedbackDestination.SINGLETON)
                .orElseGet(ProductFeedbackDestination::new);
        destination.setPublicRepository(publicName);
        destination.setPrivateRepository(privateName, privateNativeId);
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
        Workspace elsewhere =
                workspaces.save(WorkspaceTestFixtures.activeWorkspace("monitors-another-repository-" + Unique.id()));
        monitorRows.save(WorkspaceTestFixtures.repositoryMonitor(elsewhere, publicName, publicId));

        var found = statements.measure(() -> monitorQuery.workspacesMonitoring(privateId));

        assertThat(found.value())
                .isEqualTo(Stream.of(workspace.getId(), otherWorkspace.getId())
                        .sorted()
                        .toList());
        assertThat(found.sql())
                .filteredOn(sql -> sql.contains("repository_to_monitor"))
                .hasSize(1);
    }

    @Test
    void savingThePrivateRepositoryEmptiesItFromEveryWorkspaceAndLeavesTheirOtherWork() {
        long keptItem = heldIn(workspace, publicId, keptIssue);
        var connected = new Holder("connected", workspace, heldIn(workspace, privateId, issue));
        var disconnected = holder("disconnected", Unique.id());
        // The name that its repository had before a rename that no event reported, and a connection of another
        // provider that it uninstalled.
        var earlier = holder("earlier", Unique.id());
        long stoppedInstallation = Unique.id();
        var stopped = holder("stopped", stoppedInstallation);
        assertThat(jdbc.update(
                        "UPDATE connection SET state = 'DISCONNECTED' WHERE workspace_id = ?",
                        disconnected.workspace().getId()))
                .isOne();
        jdbc.update(
                "UPDATE repository_to_monitor SET name_with_owner = ? WHERE workspace_id = ? AND native_id = ?",
                oldName,
                earlier.workspace().getId(),
                privateId);
        var leftover = new Connection(
                earlier.workspace().getId(),
                IntegrationKind.GITLAB,
                new GitLabConfig("https://gitlab.example.org", 42L, null));
        ReflectionTestUtils.setField(leftover, "state", ConnectionState.DISCONNECTED);
        connections.save(leftover);
        stopMonitoring(stopped.workspace(), stoppedInstallation);
        assertThat(activityOf(stopped.workspace())).isOne();
        assertThat(removed(stopped.item())).isFalse();
        // Its issue is removed, but the file below still holds words, and no Activity names the workspace.
        long quietInstallation = Unique.id();
        var quiet = covered(quietInstallation, owner + "-quiet");
        long below = workBelow(quiet, heldIn(quiet, privateId, issue));
        stopMonitoring(quiet, quietInstallation);
        long connectedGitLab = gitLabWorkspaceWithTheSamePathAndId(owner);
        long disconnectedGitLab = gitLabWorkspaceWithTheSamePathAndId(owner + "-gone");
        assertThat(jdbc.update(
                        "UPDATE connection SET state = 'DISCONNECTED' WHERE workspace_id = ?", disconnectedGitLab))
                .isOne();
        long stuckItem = heldIn(otherWorkspace, privateId, issue);
        double before = notWithdrawn();

        // Each withdrawal step deletes this Activity, so each one fails for the other workspace.
        try (var _ = RowTrigger.refusing("activity_event", "DELETE", "OLD.workspace_id = " + otherWorkspace.getId())) {
            save(privateName);
        }

        assertThat(destination().getPrivateRepository()).isEqualTo(privateName);
        assertThat(notWithdrawn()).isEqualTo(before + 1);
        assertThat(activityOf(otherWorkspace)).isOne();
        assertThat(monitorsOf(otherWorkspace, privateId)).isOne();
        for (var holder : List.of(connected, disconnected, earlier, stopped)) {
            assertThat(monitorsOf(holder.workspace(), privateId))
                    .as(holder.name())
                    .isZero();
            assertThat(removed(holder.item())).as(holder.name()).isTrue();
            assertThat(wordsOf(holder.item())).as(holder.name()).isZero();
            // The connected workspace keeps the Activity of the public repository.
            assertThat(activityOf(holder.workspace())).as(holder.name()).isEqualTo(holder.equals(connected) ? 1 : 0);
        }
        assertThat(removed(below)).isTrue();
        assertThat(wordsOf(below)).isZero();
        assertThat(monitorsOf(workspace, publicId)).isOne();
        assertThat(removed(keptItem)).isFalse();
        assertThat(wordsOf(keptItem)).isOne();
        assertThat(syncTargets.getSyncTargetsForScope(connectedGitLab)).isNotEmpty();
        for (long gitLab : List.of(connectedGitLab, disconnectedGitLab)) {
            assertThat(number("SELECT COUNT(*) FROM repository_to_monitor WHERE workspace_id = ?", gitLab))
                    .as(
                            "the monitor of the GitLab workspace that is %s",
                            gitLab == connectedGitLab ? "connected" : "not")
                    .isEqualTo(1);
        }

        repair();

        assertThat(monitorsOf(otherWorkspace, privateId)).isZero();
        assertThat(activityOf(otherWorkspace)).isZero();
        assertThat(removed(stuckItem)).isTrue();
        assertThat(wordsOf(stuckItem)).isZero();
        assertThat(number("SELECT COUNT(*) FROM repository WHERE native_id = ?", privateId))
                .isZero();
        assertThat(number("SELECT COUNT(*) FROM issue WHERE id = ?", issue)).isZero();

        var after = rowCounts();
        repair();
        assertThat(rowCounts())
                .as("a repair after the withdrawal changes no row")
                .isEqualTo(after);
    }

    /** A workspace that holds an issue of the private repository. */
    private record Holder(String name, Workspace workspace, long item) {}

    private Holder holder(String name, long itsInstallation) {
        var covered = covered(itsInstallation, owner + "-" + name);
        return new Holder(name, covered, heldIn(covered, privateId, issue));
    }

    /** Live work with words below {@code item}, which is removed itself, in a workspace that holds no Activity. */
    private long workBelow(Workspace holder, long item) {
        long below = number(
                "INSERT INTO item(workspace_id, kind, parent_id, path, created_at) VALUES (?, 'scm.file', ?,"
                        + " 'README.md', now()) RETURNING id",
                holder.getId(),
                item);
        jdbc.update(
                "INSERT INTO item_event(id, workspace_id, item_id, name, occurred_at, found_by, decided_at, item_version,"
                        + " evidence, evidence_expires_at) VALUES (?, ?, ?, 'scm.file.changed', now(), 'WEBHOOK', now(),"
                        + " 'v1', '{\"body\":\"The words\"}'::jsonb, now() + interval '1 day')",
                UUID.randomUUID(),
                holder.getId(),
                below);
        jdbc.update("UPDATE item SET removed_at = now() WHERE id = ?", item);
        jdbc.update("DELETE FROM activity_event WHERE workspace_id = ?", holder.getId());
        return below;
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

    @Test
    void theRepairCountsAnUnknownIdAndTakesTheRenamedRepositoryOutOnceItKnowsIt() {
        long item = heldIn(workspace, privateId, issue);
        jdbc.update("UPDATE repository SET name_with_owner = ? WHERE native_id = ?", oldName, privateId);
        jdbc.update(
                "UPDATE repository_to_monitor SET name_with_owner = ? WHERE workspace_id = ? AND native_id = ?",
                oldName,
                workspace.getId(),
                privateId);
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", otherWorkspace.getId());
        stored(null);
        gitHub.remove(privateName);
        double before = notWithdrawn();

        repair();

        assertThat(notWithdrawn()).isEqualTo(before + 1);
        assertThat(destination().getPrivateRepositoryNativeId()).isNull();
        assertThat(monitorsOf(workspace, privateId)).isOne();
        assertThat(monitorsOf(otherWorkspace, privateId)).isOne();
        assertThat(activityOf(workspace)).isOne();
        // It stays closed under its name until then.
        assertThat(scopeFilter.isRepositoryAllowed(privateName, privateId)).isFalse();

        gitHub.put(privateName, privateId);
        repair();

        assertThat(destination().getPrivateRepositoryNativeId()).isEqualTo(privateId);
        assertThat(notWithdrawn()).isEqualTo(before + 1);
        assertThat(monitorsOf(workspace, privateId)).isZero();
        assertThat(monitorsOf(otherWorkspace, privateId)).isZero();
        assertThat(activityOf(workspace)).isZero();
        assertThat(removed(item)).isTrue();
        assertThat(wordsOf(item)).isZero();
        assertThat(monitorsOf(publicName)).isEqualTo(2);
    }

    @Test
    void aStoredIdStaysUntilAnAdminAcceptsTheRepositoryThatTookTheName() {
        stored(privateId);
        long another = Unique.id();
        gitHub.put(privateName, another);
        double before = alertCount("another_repository");

        repair();

        assertThat(alertCount("another_repository")).isEqualTo(before + 1);
        assertThat(destination().getPrivateRepositoryNativeId()).isEqualTo(privateId);
        assertThat(destinations.get().privateCheck()).isEqualTo(RepositoryCheck.ANOTHER_REPOSITORY);
        assertThat(monitorsOf(privateName)).isZero();

        // A save of another field, such as the pause, sends the same name.
        save(privateName);

        assertThat(destination().getPrivateRepositoryNativeId()).isEqualTo(privateId);
        assertThat(destinations.get().privateCheck()).isEqualTo(RepositoryCheck.ANOTHER_REPOSITORY);
        assertThat(scopeFilter.isRepositoryAllowed(renamed, privateId)).isFalse();

        save(privateName, true);

        assertThat(destination().getPrivateRepositoryNativeId()).isEqualTo(another);
        assertThat(destinations.get().privateCheck()).isEqualTo(RepositoryCheck.INSTALLED);
        // The name did not change, so only the ID shows in the audit what the admin accepted.
        assertThat(jdbc.queryForList(
                        "SELECT details::jsonb ->> 'privateRepositoryNativeId' FROM auth_event WHERE acting_account_id = ?"
                                + " AND event_type = 'PRODUCT_FEEDBACK_DESTINATIONS_CHANGED' ORDER BY occurred_at",
                        String.class,
                        admin))
                .containsExactly(String.valueOf(privateId), String.valueOf(another));
    }

    @Test
    void aMonitoredRepositoryThatTakesThePrivateNameLeavesTheSyncWhileTheIdIsNotKnown() {
        jdbc.update(
                "UPDATE repository_to_monitor SET name_with_owner = ? WHERE workspace_id = ? AND native_id = ?",
                oldName,
                workspace.getId(),
                privateId);
        stored(null);

        monitors.ensureAllInstallationRepositoriesCovered(installation, null, true);

        assertThat(number(
                        "SELECT COUNT(*) FROM repository_to_monitor WHERE workspace_id = ? AND native_id = ?"
                                + " AND name_with_owner = ?",
                        workspace.getId(),
                        privateId,
                        privateName))
                .isOne();
        var synced = syncTargets.getSyncTargetsForScope(workspace.getId()).stream()
                .map(target -> target.nativeId())
                .toList();
        assertThat(synced).contains(publicId).doesNotContain(privateId);
    }

    /** Every number that a repair must leave alone once the repository is out. */
    private List<Long> rowCounts() {
        return List.of(
                monitorsOf(privateName),
                monitorsOf(publicName),
                activityOf(workspace),
                activityOf(otherWorkspace),
                number(
                        "SELECT COUNT(*) FROM repository WHERE native_id IN (?, ?, ?)",
                        publicId,
                        privateId,
                        nextPrivateId),
                number("SELECT COUNT(*) FROM issue WHERE id IN (?, ?)", issue, keptIssue),
                number(
                        "SELECT COUNT(*) FROM item WHERE removed_at IS NULL AND workspace_id IN (?, ?)",
                        workspace.getId(),
                        otherWorkspace.getId()),
                number(
                        "SELECT COUNT(*) FROM item_event WHERE workspace_id IN (?, ?)",
                        workspace.getId(),
                        otherWorkspace.getId()));
    }

    @Test
    void enumerationWithdrawsARenamedPrivateRepositoryWithItsHistory() {
        long item = heldIn(workspace, privateId, issue);
        heldIn(otherWorkspace, privateId, issue);
        long repository = repositoryId(privateId);
        long parent = number("SELECT parent_id FROM item WHERE id=?", item);
        jdbc.update(
                "UPDATE repository_to_monitor SET name_with_owner = ? WHERE workspace_id = ? AND native_id = ?",
                oldName,
                workspace.getId(),
                privateId);
        stored(privateId);

        monitors.ensureAllInstallationRepositoriesCovered(installation, List.of(oldName), true);

        assertThat(monitorsOf(oldName)).isZero();
        assertThat(number("SELECT COUNT(*) FROM item WHERE id=? AND removed_at IS NOT NULL", parent))
                .isOne();
        assertThat(activityOf(workspace)).isZero();
        assertThat(number("SELECT COUNT(*) FROM item WHERE id = ? AND removed_at IS NOT NULL", item))
                .isEqualTo(1);
        assertThat(number(
                        "SELECT COUNT(*) FROM item_event WHERE item_id = ? AND evidence::text LIKE '%The words%'",
                        item))
                .isZero();

        // The mirror stays while another workspace monitors the repository, and goes with the last one.
        assertThat(number("SELECT COUNT(*) FROM repository WHERE id=?", repository))
                .isOne();
        monitors.ensureAllInstallationRepositoriesCovered(otherInstallation, null, true);
        assertThat(monitorsOf(otherWorkspace, privateId)).isZero();
        assertThat(activityOf(otherWorkspace)).isZero();
        assertThat(number("SELECT COUNT(*) FROM repository WHERE id=?", repository))
                .isZero();
    }

    @Test
    void repositorySyncStoresNothingOfARenamedPrivateRepository() {
        jdbc.update("UPDATE repository SET name_with_owner = ? WHERE native_id = ?", oldName, privateId);
        jdbc.update(
                "UPDATE repository_to_monitor SET name_with_owner = ? WHERE workspace_id = ? AND native_id = ?",
                oldName,
                workspace.getId(),
                privateId);
        stored(privateId);
        var clients = mock(GitHubGraphQlClientProvider.class);
        var webClient = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, "application/json")
                        .body("""
                                {"data":{"repository":{"databaseId":%d,"name":"reports",
                                "nameWithOwner":"%s"}}}
                                """.formatted(privateId, privateName))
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

        long providerId = Objects.requireNonNull(provider.getId());
        var read =
                syncTargets.beginRepositoryReads(workspace.getId(), providerId).forRepository(privateId);
        assertThat(service.syncRepository(workspace.getId(), oldName, providerId, privateId, read))
                .isEmpty();
        assertThat(number(
                        "SELECT COUNT(*) FROM repository WHERE native_id = ? AND name_with_owner = ?",
                        privateId,
                        oldName))
                .isOne();
    }

    @Test
    void shouldKeepThePrivateRepositoryOutUnderEveryNameUntilAnotherOneReplacesIt() {
        Workspace manual = manualWorkspace();
        long manualId = Objects.requireNonNull(manual.getId());
        // The admin names it, in capitals, while a manual add looks it up.
        doAnswer(call -> {
                    save(privateName.toUpperCase(Locale.ROOT));
                    return Optional.of(new RepositoryIdentity(privateId, privateName));
                })
                .when(githubIdentities)
                .resolve(manualId, privateName);
        assertThatThrownBy(() -> manualMonitors.add(manual, privateName))
                .isInstanceOf(RepositoryExcludedFromWorkspacesException.class);
        assertThat(monitorsOf(manual, privateId)).isZero();
        assertThat(destination().getPrivateRepository()).isEqualToIgnoringCase(privateName);
        assertThat(monitorsOf(privateName)).isZero();

        assertThat(scopeFilter.isRepositoryAllowed(privateName, privateId)).isFalse();
        assertThat(scopeFilter.isRepositoryAllowed(publicName, publicId)).isTrue();
        assertThatThrownBy(() -> manualMonitors.add(workspace, privateName))
                .isInstanceOfSatisfying(RepositoryExcludedFromWorkspacesException.class, refused -> {
                    assertThat(refused.getBody().getDetail()).contains("out of workspaces");
                    assertThat(refused.getBody().getDetail()).doesNotContainIgnoringCase("feedback");
                });
        // Under a new name only the ID refuses it.
        doReturn(Optional.of(new RepositoryIdentity(privateId, renamed)))
                .when(githubIdentities)
                .resolve(manualId, renamed);
        assertThatThrownBy(() -> manualMonitors.add(manual, renamed))
                .isInstanceOf(RepositoryExcludedFromWorkspacesException.class);
        assertThat(number("SELECT COUNT(*) FROM repository_to_monitor WHERE workspace_id=?", manualId))
                .isZero();

        // An org-wide installation does not bring it back, nor does it add another repository that takes the name.
        monitors.ensureAllInstallationRepositoriesCovered(installation, List.of(privateName), true);
        assertThat(monitorsOf(privateName)).isZero();
        assertThat(number("SELECT COUNT(*) FROM repository WHERE native_id = ?", privateId))
                .isZero();
        long another = Unique.id();
        gitHubLists(repository(publicId, publicName, false), repository(another, privateName, true));
        monitors.ensureAllInstallationRepositoriesCovered(installation, null, true);
        assertThat(number("SELECT COUNT(*) FROM repository_to_monitor WHERE native_id = ?", another))
                .isZero();

        // After a rename it stays out, and a monitored repository that took its old name stays in.
        jdbc.update("UPDATE repository_to_monitor SET name_with_owner = ? WHERE native_id = ?", privateName, publicId);
        gitHubLists(
                repository(privateId, renamed, true),
                repository(publicId, privateName, false),
                repository(nextPrivateId, nextPrivateName, true));
        monitors.ensureAllInstallationRepositoriesCovered(installation, null, true);
        repair();
        assertThat(monitorsOf(renamed)).isZero();
        assertThat(number(
                        "SELECT COUNT(*) FROM repository_to_monitor WHERE native_id = ? AND name_with_owner = ?",
                        publicId,
                        privateName))
                .isEqualTo(2);
        assertThat(scopeFilter.isRepositoryAllowed(renamed, privateId)).isFalse();
        assertThat(scopeFilter.isRepositoryAllowed(privateName, publicId)).isTrue();

        save(nextPrivateName);
        monitors.ensureAllInstallationRepositoriesCovered(installation, null, true);
        assertThat(destination().getPrivateRepository()).isEqualTo(nextPrivateName);
        assertThat(destination().getPrivateRepositoryNativeId()).isEqualTo(nextPrivateId);
        assertThat(scopeFilter.isRepositoryAllowed(renamed, privateId)).isTrue();
        assertThat(monitorsOf(renamed)).isEqualTo(1);
        assertThat(monitorsOf(nextPrivateName)).isZero();
        // A repair that read the old destination before the replacement, and runs after it.
        events.publishEvent(excluded(privateId));
        assertThat(monitorsOf(renamed)).isEqualTo(1);
    }

    private Workspace manualWorkspace() {
        Workspace manual = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("manual-private")));
        var connection = new Connection(manual.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connections.save(connection);
        return manual;
    }

    @Test
    void shouldWithdrawOnlyAfterTheExclusionEventCommitsAndKeepAFiledReport() {
        long reporter = newAccount("A reporter");
        UUID report = filedReport(reporter);
        long item = heldIn(workspace, privateId, issue);
        stored(privateId);
        transactions.executeWithoutResult(status -> {
            events.publishEvent(excluded(privateId));
            assertThat(monitorsOf(privateName)).isEqualTo(2);
            status.setRollbackOnly();
        });
        assertThat(monitorsOf(privateName)).isEqualTo(2);
        assertThat(activityOf(workspace)).isOne();
        assertThat(number("SELECT COUNT(*) FROM item WHERE id=? AND removed_at IS NULL", item))
                .isOne();

        transactions.executeWithoutResult(status -> {
            events.publishEvent(excluded(privateId));
            assertThat(monitorsOf(privateName)).isEqualTo(2);
        });

        assertThat(monitorsOf(privateName)).isZero();
        assertThat(activityOf(workspace)).isZero();
        assertThat(number("SELECT COUNT(*) FROM item WHERE id=? AND removed_at IS NOT NULL", item))
                .isOne();
        assertThat(number("SELECT COUNT(*) FROM issue WHERE id = ?", issue)).isZero();
        // The report whose issue the mirror no longer holds keeps its filing, its view and its follow-up.
        ScheduledLocks.free(jdbc, FollowService.class, "followDue");
        follow.followDue();
        var seen = reports.mine(reporter, false).stream()
                .filter(candidate -> candidate.id().equals(report))
                .findFirst()
                .orElseThrow();
        assertThat(seen.message()).isEqualTo("The list jumps");
        assertThat(seen.issueClosedAs()).isEqualTo("completed");
        assertThat(filings.findById(report).orElseThrow().getState()).isEqualTo(FilingState.FILED);
    }

    /** A report that was filed as the private repository's issue, which GitHub closed since. */
    private UUID filedReport(long reporter) {
        var destination = new ProductFeedbackDestination();
        destination.setPublicRepository(publicName);
        destinationRows.save(destination);
        UUID report = feedback.add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "The list jumps", null, false),
                        reporter,
                        null,
                        false)
                .id();
        String nodeId = "I_" + issue;
        jdbc.update(
                "UPDATE product_feedback_filing SET state = 'FILED', route = 'PRIVATE', issue_number = 91, issue_url = ?,"
                        + " issue_node_id = ?, repository = ?, repository_id = 1, repository_node_id = 'node',"
                        + " issue_open = true, followed_at = NULL WHERE feedback_id = ?",
                "https://github.com/" + privateName + "/issues/91",
                nodeId,
                privateName,
                report);
        when(updates.states(any()))
                .thenReturn(List.of(new ProductFeedbackIssues.IssueState(nodeId, false, "completed", List.of(), null)));
        return report;
    }

    private long gitLabWorkspaceWithTheSamePathAndId(String login) {
        var gitLab = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connections, WorkspaceTestFixtures.gitLabPatWorkspace(login), "https://gitlab.example.org");
        monitorRows.save(WorkspaceTestFixtures.repositoryMonitor(gitLab, privateName, privateId));
        return Objects.requireNonNull(gitLab.getId());
    }
}
