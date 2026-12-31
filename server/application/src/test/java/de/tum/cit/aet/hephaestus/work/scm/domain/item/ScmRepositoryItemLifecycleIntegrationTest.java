package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.events.GitHubPayloads;
import de.tum.cit.aet.hephaestus.work.integrations.github.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.events.GitLabPayloads;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class ScmRepositoryItemLifecycleIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private ScmItemEventRecorder recorder;

    @Autowired
    private ScmRepositoryItemLifecycle lifecycle;

    @Autowired
    private ScmWorkspaceContentEraser eraser;

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private MonitoredRepositoryQuery scope;

    @Autowired
    private StoredWorkReader stored;

    @Autowired
    private ScmRepositoryAccess access;

    @Autowired
    private GitLabStoppedProjectService stoppedProjects;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ActiveGitLabStops stops;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MergeRequestRepository mergeRequests;

    @Autowired
    private ItemRepository items;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRegisterAnEmptyRepositoryAfterSyncAndReuseItsItemForLaterPullRequests(IdentityProviderType type) {
        var fixture = fixture(type);
        var monitor = monitor(fixture.workspace(), fixture.repository());
        assertThat(repositoryItemIds(fixture)).isEmpty();

        reconcile(monitor, fixture.repository());
        long itemId = repositoryItemId(fixture);
        reconcile(monitor, fixture.repository());
        assertThat(repositoryItemIds(fixture)).containsExactly(itemId);
        assertActive(fixture.workspace(), itemId, true);
        assertThat(monitoringChanges(fixture))
                .as("A sync of an unchanged repository must not end the running answers of the workspace")
                .isZero();

        long pullId = mirroredPull(fixture.repository(), 1);
        transactions.executeWithoutResult(status -> publisher.publishEvent(new ScmDomainEvent.PullRequestCreated(
                payload(fixture.repository(), pullId),
                EventContext.forSync(fixture.workspace().getId(), null, type, Instant.now()))));

        assertThat(repositoryItemIds(fixture)).containsExactly(itemId);
        assertThat(items.findOnConnection(
                        fixture.workspace().getId(),
                        ScmItemEvents.PULL_REQUEST.value(),
                        pullId,
                        monitor.connectionId()))
                .hasValueSatisfying(item -> assertThat(item.getParentId()).isEqualTo(itemId));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldIndexAlreadyMirroredWorkWithoutAnEventWhenAnotherWorkspaceMonitorsTheRepository(
            IdentityProviderType type) {
        var fixture = fixture(type);
        var monitor = monitor(fixture.workspace(), fixture.repository());
        reconcile(monitor, fixture.repository());
        long pullId = mirroredPull(fixture.repository(), 1);
        long issueId = mirroredIssue(fixture.repository(), 2, false);
        long deletedId = mirroredIssue(fixture.repository(), 3, true);
        var other = connectedWorkspace(
                type,
                providers
                        .findById(fixture.repository().providerId())
                        .orElseThrow()
                        .getServerUrl());
        var otherMonitor = monitor(other, fixture.repository());

        reconcile(otherMonitor, fixture.repository());

        long holder = items.findOnConnection(
                        other.getId(),
                        ScmItemEvents.REPOSITORY.value(),
                        fixture.repository().id(),
                        WorkspaceTestFixtures.sourceId(other.getId()))
                .orElseThrow()
                .getId();
        long pullItem = memberId(other, ScmItemEvents.PULL_REQUEST, pullId, holder);
        long issueItem = memberId(other, ScmItemEvents.ISSUE, issueId, holder);
        assertThat(items.findSource(other.getId(), ScmItemEvents.ISSUE.value(), deletedId))
                .isEmpty();
        assertThat(items.findSource(fixture.workspace().getId(), ScmItemEvents.PULL_REQUEST.value(), pullId))
                .isEmpty();

        reconcile(monitor, fixture.repository());
        reconcile(otherMonitor, fixture.repository());

        memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, repositoryItemId(fixture));
        assertThat(memberId(other, ScmItemEvents.PULL_REQUEST, pullId, holder)).isEqualTo(pullItem);
        assertThat(memberId(other, ScmItemEvents.ISSUE, issueId, holder)).isEqualTo(issueItem);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM item_event WHERE workspace_id IN (?, ?)",
                        Long.class,
                        fixture.workspace().getId(),
                        other.getId()))
                .isZero();
    }

    @Test
    void shouldNotIndexMirroredWorkWhenTheWorkspaceHasNoConnectionToItsProvider() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        mirroredPull(fixture.repository(), 1);
        mirroredIssue(fixture.repository(), 2, false);
        var stranger = connectedWorkspace(IdentityProviderType.GITLAB, "https://" + UUID.randomUUID() + ".test");

        reconcile(monitor(stranger, fixture.repository()), fixture.repository());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM item WHERE workspace_id=?", Long.class, stranger.getId()))
                .isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepMemberIdentitiesAndIndexWorkMirroredMeanwhileWhenMonitoringResumes(IdentityProviderType type) {
        var fixture = fixture(type);
        var monitor = monitor(fixture.workspace(), fixture.repository());
        long pullId = mirroredPull(fixture.repository(), 1);
        long deletedId = mirroredIssue(fixture.repository(), 3, false);
        assign(pullId, fixture.repository().providerId());
        reconcile(monitor, fixture.repository());
        long holder = repositoryItemId(fixture);
        long pullItem = memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, holder);
        long deletedItem = memberId(fixture.workspace(), ScmItemEvents.ISSUE, deletedId, holder);
        String name = type == IdentityProviderType.GITLAB ? "!1 Mirrored pull request" : "#1 Mirrored pull request";
        assertThat(named(pullItem)).isEqualTo(name);
        assertThat(people(pullItem)).isOne();

        syncTargets.removeSyncTarget(monitor.id());
        assertActive(fixture.workspace(), holder, false);
        assertThat(named(pullItem)).isNull();
        assertThat(people(pullItem)).isZero();
        long issueId = mirroredIssue(fixture.repository(), 2, false);
        assertThat(items.findSource(fixture.workspace().getId(), ScmItemEvents.ISSUE.value(), issueId))
                .isEmpty();
        jdbc.update("UPDATE " + issueTable(fixture.repository()) + " SET deleted_at=now() WHERE id=?", deletedId);
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());

        assertThat(repositoryItemIds(fixture)).containsExactly(holder);
        assertActive(fixture.workspace(), holder, true);
        assertThat(memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, holder))
                .isEqualTo(pullItem);
        assertThat(named(pullItem))
                .as("the tool reported no change, and the work has its name again")
                .isEqualTo(name);
        assertThat(people(pullItem)).isOne();
        assertThat(named(memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, holder)))
                .isEqualTo("#2 Mirrored issue");
        assertActive(fixture.workspace(), deletedItem, false);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRemoveOnlyTheWorkspaceItemAndRestoreItsIdentityWhenMonitoringResumes(IdentityProviderType type) {
        var fixture = fixture(type);
        var monitor = monitor(fixture.workspace(), fixture.repository());
        reconcile(monitor, fixture.repository());
        long itemId = repositoryItemId(fixture);
        var other = connectedWorkspace(
                type,
                providers
                        .findById(fixture.repository().providerId())
                        .orElseThrow()
                        .getServerUrl());
        reconcile(monitor(other, fixture.repository()), fixture.repository());
        long otherItemId = items.findOnConnection(
                        other.getId(),
                        ScmItemEvents.REPOSITORY.value(),
                        fixture.repository().id(),
                        WorkspaceTestFixtures.sourceId(other.getId()))
                .orElseThrow()
                .getId();

        syncTargets.removeSyncTarget(monitor.id());

        assertActive(fixture.workspace(), itemId, false);
        assertActive(other, otherItemId, true);
        assertThat(stored.repository(fixture.repository().id())).isPresent();
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        assertThat(repositoryItemIds(fixture)).containsExactly(itemId);
        assertActive(fixture.workspace(), itemId, true);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldUnindexAnInstallationRemovalAndKeepAGitLabStopThroughTheWorkspaceMonitorService(
            IdentityProviderType type) {
        var fixture = fixture(type);
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        long itemId = repositoryItemId(fixture);
        var other = connectedWorkspace(
                type,
                providers
                        .findById(fixture.repository().providerId())
                        .orElseThrow()
                        .getServerUrl());
        reconcile(monitor(other, fixture.repository()), fixture.repository());

        if (type == IdentityProviderType.GITHUB) {
            monitorService.removeRepositoryMonitorsForInstallation(
                    installationId(fixture.workspace()),
                    List.of(new RepositoryRemoval(
                            fixture.repository().nativeId(),
                            fixture.repository().path())));
        } else {
            monitorService.removeRepositoryFromMonitor(
                    fixture.workspace().getWorkspaceSlug(),
                    WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                    fixture.repository().path());
        }

        assertActive(fixture.workspace(), itemId, type == IdentityProviderType.GITLAB);
        assertThat(stored.repository(fixture.repository().id())).isPresent();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRemoveTheItemBeforeDeletingTheLastMonitoredRepository(IdentityProviderType type) {
        var fixture = fixture(type);
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        long itemId = repositoryItemId(fixture);
        long changesBefore;

        if (type == IdentityProviderType.GITHUB) {
            changesBefore = monitoringChanges(fixture);
            monitorService.removeRepositoryMonitorsForInstallation(
                    installationId(fixture.workspace()),
                    List.of(new RepositoryRemoval(
                            fixture.repository().nativeId(),
                            fixture.repository().path())));
        } else {
            monitorService.removeRepositoryFromMonitor(
                    fixture.workspace().getWorkspaceSlug(),
                    WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                    fixture.repository().path());
            assertThat(stored.repository(fixture.repository().id())).isPresent();
            var stopped = stoppedProjects.getStoppedProjects(
                    fixture.workspace().getId(),
                    WorkspaceTestFixtures.sourceId(fixture.workspace().getId()));
            assertThat(stopped)
                    .singleElement()
                    .satisfies(project -> assertThat(project.itemId()).isEqualTo(itemId));
            // A GitLab Stop announces a change too: count from the removal on.
            changesBefore = monitoringChanges(fixture);
            stoppedProjects.removeStoppedProject(
                    fixture.workspace().getId(),
                    WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                    fixture.repository().nativeId(),
                    stopped.getFirst().receipt());
        }

        assertActive(fixture.workspace(), itemId, false);
        assertThat(stored.repository(fixture.repository().id())).isEmpty();
        // The removal tells running Hephaestus turns of the workspace that what they may read changed.
        assertThat(monitoringChanges(fixture)).isGreaterThan(changesBefore);
    }

    @Test
    void shouldRemoveTheWorkOfEachConnectionOfTheWorkspaceWhenGitHubDeletesARepository() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        long space = fixture.workspace().getId();
        var repository = fixture.repository();
        reconcile(monitor(fixture.workspace(), repository), repository);
        long itemId = repositoryItemId(fixture);
        reconcile(secondMonitor(fixture), repository);
        assertThat(repositoryItemId(fixture)).isEqualTo(itemId);
        var other = sharing(fixture, IdentityProviderType.GITHUB);
        reconcile(connected(other, WorkspaceTestFixtures.sourceId(other.getId()), repository), repository);
        long otherItemId = items.findOnConnection(
                        other.getId(),
                        ScmItemEvents.REPOSITORY.value(),
                        repository.id(),
                        WorkspaceTestFixtures.sourceId(other.getId()))
                .orElseThrow()
                .getId();
        assertActive(fixture.workspace(), itemId, true);

        monitorService.removeDeletedRepository(
                space, WorkspaceTestFixtures.sourceId(space), repository.providerId(), repository.nativeId());

        assertActive(fixture.workspace(), itemId, false);
        // GitHub tells each workspace itself.
        assertActive(other, otherItemId, true);
    }

    /** One connection stops, and the work stays while the other one reads it. It ends with the last one. */
    @Test
    void shouldKeepTheItemUntilTheLastConnectionStops() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        long space = fixture.workspace().getId();
        var repository = fixture.repository();
        long issueId = mirroredIssue(repository, 1, false);
        var first = monitor(fixture.workspace(), repository);
        reconcile(first, repository);
        var second = secondMonitor(fixture);
        reconcile(second, repository);
        long holder = repositoryItemId(fixture);
        long issue = memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, holder);

        stop(first, repository);

        assertActive(fixture.workspace(), holder, true);
        assertThat(named(issue)).isEqualTo("#1 Mirrored issue");
        assertThat(items.findByIdAndWorkspaceId(issue, space).orElseThrow().getConnectionId())
                .isEqualTo(second.connectionId());
        // The first connection stays on record as one that read the work before. That opens nothing.
        assertThat(jdbc.queryForList(
                        "SELECT connection_id FROM item_reader WHERE item_id=? AND ended_at IS NOT NULL",
                        Long.class,
                        issue))
                .containsExactly(first.connectionId());
        assertThatThrownBy(() -> access.authorize(
                        space,
                        first.connectionId(),
                        stored.repository(repository.id()).orElseThrow()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        denied -> assertThat(denied.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));

        stop(second, repository);

        assertActive(fixture.workspace(), holder, false);
        assertThat(named(issue)).isNull();
    }

    /**
     * The sync reads that the repository is monitored. Then the stop removes the monitor, ends the item and commits, and
     * only then the sync writes. Its old answer must not bring the import back. While the stop holds the repository, the
     * sync is refused at once and its transaction rolls back. When it runs again, it asks again and finds the stop.
     */
    @Test
    void shouldNotBringBackARepositoryThatStoppedAfterTheSyncFoundItMonitored() throws Exception {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var repository = fixture.repository();
        var monitor = monitor(fixture.workspace(), repository);
        reconcile(monitor, repository);
        long holder = repositoryItemId(fixture);

        var stop = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.queryForObject("SELECT id FROM github.repository WHERE id=? FOR UPDATE", Long.class, repository.id());
            stop(monitor, repository);
        });
        var sync = CompletableFuture.runAsync(() -> confirm(monitor, repository));
        stop.commitAfter(sync);
        assertThatThrownBy(() -> sync.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(CannotAcquireLockException.class);
        assertActive(fixture.workspace(), holder, false);

        confirm(monitor, repository);

        assertActive(fixture.workspace(), holder, false);
    }

    private Connected secondMonitor(Fixture fixture) {
        var second = new Connection(
                fixture.workspace().getId(), IntegrationKind.GITHUB, new GitHubAppConfig(randomId(), null));
        ConnectionFixtures.confirmRoot(second, new Connection.Root(randomId(), AccountType.ORG, "second", null));
        ConnectionFixtures.reachState(second, ConnectionState.ACTIVE);
        long connection =
                Objects.requireNonNull(connections.saveAndFlush(second).getId());
        var repository = fixture.repository();
        return connect(fixture.workspace(), connection, repository);
    }

    private void stop(Connected monitor, Place repository) {
        transactions.executeWithoutResult(status -> {
            jdbc.update("DELETE FROM " + repository.connectedTable() + " WHERE id=?", monitor.id());
            confirm(monitor, repository);
        });
    }

    private void confirm(Connected monitor, Place repository) {
        lifecycle.onMonitoringChanged(new RepositoryMonitoringChangedEvent(
                monitor.workspaceId(), monitor.connectionId(), List.of(repository.id())));
    }

    /** The workspace's announced monitoring changes that name the fixture's repository. */
    private long monitoringChanges(Fixture fixture) {
        return events
                .of(
                        RepositoryMonitoringChangedEvent.class,
                        RepositoryMonitoringChangedEvent::workspaceId,
                        fixture.workspace().getId())
                .stream()
                .filter(change ->
                        change.repositoryIds().contains(fixture.repository().id()))
                .count();
    }

    @Test
    void shouldRetainTheProjectAndItsIndexedWorkWhenGitLabStopsTheLastMonitor() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        var monitor = monitor(fixture.workspace(), fixture.repository());
        long pullId = mirroredPull(fixture.repository(), 1);
        long issueId = mirroredIssue(fixture.repository(), 2, false);
        reconcile(monitor, fixture.repository());
        long holder = repositoryItemId(fixture);
        long pullItem = memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, holder);
        long issueItem = memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, holder);

        monitorService.removeRepositoryFromMonitor(
                fixture.workspace().getWorkspaceSlug(),
                WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                fixture.repository().path());

        assertThat(connectedNativeIds(monitor, fixture.repository())).isEmpty();
        assertThat(stops.find(fixture.workspace().getId())
                        .orElseThrow()
                        .excludes(fixture.repository().nativeId()))
                .isTrue();
        assertThat(stored.repository(fixture.repository().id())).isPresent();
        assertThat(stored.change(pullId)).isPresent();
        assertThat(stored.issue(issueId)).isPresent();
        assertThat(repositoryItemIds(fixture)).containsExactly(holder);
        assertActive(fixture.workspace(), holder, true);
        assertThat(memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, holder))
                .isEqualTo(pullItem);
        assertThat(memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, holder))
                .isEqualTo(issueItem);
    }

    @Test
    void shouldDenyLiveScopeAndSourceAccessWhenGitLabStopsAProjectWhoseWorkIsRetained() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        var stopped = fixture.repository();
        long pullId = mirroredPull(stopped, 1);
        reconcile(monitor(fixture.workspace(), stopped), stopped);
        long holder = repositoryItemId(fixture);
        var sibling = repository(
                providers.findById(stopped.providerId()).orElseThrow(),
                fixture.workspace().getAccountLogin() + "/sibling");
        reconcile(monitor(fixture.workspace(), sibling), sibling);
        long siblingItem = items.findOnConnection(
                        fixture.workspace().getId(),
                        ScmItemEvents.REPOSITORY.value(),
                        sibling.id(),
                        WorkspaceTestFixtures.sourceId(fixture.workspace().getId()))
                .orElseThrow()
                .getId();
        assertThat(scope.repositories(fixture.workspace().getId())).containsKeys(holder, siblingItem);
        access.authorize(
                fixture.workspace().getId(),
                WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                stored.repository(stopped.id()).orElseThrow());

        monitorService.removeRepositoryFromMonitor(
                fixture.workspace().getWorkspaceSlug(),
                WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                stopped.path());

        assertThat(scope.repositories(fixture.workspace().getId()))
                .doesNotContainKey(holder)
                .containsKey(siblingItem);
        assertThatThrownBy(() -> access.authorize(
                        fixture.workspace().getId(),
                        WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                        stored.repository(stopped.id()).orElseThrow()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        denied -> assertThat(denied.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
        access.authorize(
                fixture.workspace().getId(),
                WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                stored.repository(sibling.id()).orElseThrow());
        assertThat(stored.repository(stopped.id())).isPresent();
        assertActive(fixture.workspace(), holder, true);
        memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, holder);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepNoActiveItemWhenAnEventOfASharedRepositoryIsRecordedWhileOneWorkspaceIsErased(
            IdentityProviderType type) throws Exception {
        var fixture = fixture(type);
        monitor(fixture.workspace(), fixture.repository());
        var leaving = sharing(fixture, type);
        long pullId = mirroredPull(fixture.repository(), 1);

        var recording = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> recorder.onPullRequest(new ScmDomainEvent.PullRequestCreated(
                        payload(fixture.repository(), pullId),
                        EventContext.forSync(fixture.workspace().getId(), null, type, Instant.now()))));
        var erasure = CompletableFuture.runAsync(() -> eraser.eraseWorkspaceScmMirror(leaving.getId()));
        recording.commitAfter(erasure);
        erasure.get(20, TimeUnit.SECONDS);

        assertActive(fixture.workspace(), repositoryItemId(fixture), true);
        assertUnindexed(leaving, fixture.repository());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepNoActiveItemWhenTheRepositoryIsIndexedWhileItsWorkspaceIsErased(IdentityProviderType type)
            throws Exception {
        var fixture = fixture(type);
        monitor(fixture.workspace(), fixture.repository());
        var leaving = sharing(fixture, type);

        var indexing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> lifecycle.onMonitoringChanged(new RepositoryMonitoringChangedEvent(
                        leaving.getId(),
                        WorkspaceTestFixtures.sourceId(leaving.getId()),
                        List.of(fixture.repository().id()))));
        var erasure = CompletableFuture.runAsync(() -> eraser.eraseWorkspaceScmMirror(leaving.getId()));
        indexing.commitAfter(erasure);
        erasure.get(20, TimeUnit.SECONDS);

        assertUnindexed(leaving, fixture.repository());
    }

    /**
     * The end of an item takes no lock on the monitored repository, so the two meet on the repository item. New work has
     * no row that the end can see, and a new assignee changes no column of a known item.
     */
    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void shouldNameNobodyWhenTheRepositoryEndsMeanwhile(boolean newWork, boolean endFirst) throws Exception {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var monitor = monitor(fixture.workspace(), fixture.repository());
        long pullId;
        if (newWork) {
            reconcile(monitor, fixture.repository());
            pullId = mirroredPull(fixture.repository(), 1);
        } else {
            pullId = mirroredPull(fixture.repository(), 1);
            reconcile(monitor, fixture.repository());
        }
        long holder = repositoryItemId(fixture);
        assign(pullId, fixture.repository().providerId());
        Runnable sync = newWork
                ? () -> lifecycle.onMonitoringChanged(new RepositoryMonitoringChangedEvent(
                        fixture.workspace().getId(),
                        monitor.connectionId(),
                        List.of(fixture.repository().id())))
                : () -> items.refreshSources(ScmItemEvents.PULL_REQUEST.value(), new Long[] {pullId});
        Runnable end = () -> items.remove(fixture.workspace().getId(), holder, Instant.now());

        var first = HeldTransaction.holdIn(transactions, jdbc, endFirst ? end : sync);
        var second = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> (endFirst ? sync : end).run()));
        first.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);

        long pullItem = memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, holder);
        // A sync of a repository that the workspace still monitors brings an ended import back.
        boolean back = newWork && endFirst;
        assertActive(fixture.workspace(), holder, back);
        assertThat(named(pullItem)).isEqualTo(back ? "#1 Mirrored pull request" : null);
        assertThat(people(pullItem)).isEqualTo(back ? 1 : 0);
    }

    /** Each holds the row of its own issue until the commit, so neither may ask for the row of the other one. */
    @Test
    void shouldRecordEventsOfTwoIssuesOfOneRepositoryAtTheSameTime() throws Exception {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var works =
                List.of(mirroredIssue(fixture.repository(), 1, false), mirroredIssue(fixture.repository(), 2, false));
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        long holder = repositoryItemId(fixture);
        var bothChanged = new CyclicBarrier(2);

        var events = works.stream()
                .map(work -> CompletableFuture.runAsync(
                        () -> transactions.executeWithoutResult(status -> {
                            jdbc.update("UPDATE github.issue SET title='Changed' WHERE id=?", work);
                            try {
                                bothChanged.await(20, TimeUnit.SECONDS);
                            } catch (Exception failure) {
                                throw new IllegalStateException(failure);
                            }
                            publishChange(fixture.workspace(), work);
                        }),
                        Thread::startVirtualThread))
                .toList();
        for (var event : events) event.get(20, TimeUnit.SECONDS);

        for (long work : works) {
            long item = memberId(fixture.workspace(), ScmItemEvents.ISSUE, work, holder);
            assertThat(named(item)).endsWith(" Changed");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM item_event WHERE item_id=?", Long.class, item))
                    .isOne();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            authored_text_erased=true                     | true
            authored_text_erased=true                     | false
            confidential=true                             | true
            confidential=true                             | false
            """)
    void shouldNameNoWorkThatIsErasedOrHiddenDuringARefresh(String change, boolean changeFirst) throws Exception {
        var fixture = fixture(IdentityProviderType.GITLAB);
        long issueId = mirroredIssue(fixture.repository(), 1, false);
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        long item = memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, repositoryItemId(fixture));
        jdbc.update("UPDATE gitlab.issue SET title='Newer title' WHERE id=?", issueId);
        Runnable hide = () -> jdbc.update("UPDATE gitlab.issue SET " + change + " WHERE id=?", issueId);
        Runnable refresh = () -> items.refreshSources(ScmItemEvents.ISSUE.value(), new Long[] {issueId});

        var first = HeldTransaction.holdIn(transactions, jdbc, changeFirst ? hide : refresh);
        var second = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> (changeFirst ? refresh : hide).run()));
        first.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);

        assertThat(jdbc.queryForMap("SELECT title, url FROM item WHERE id=?", item)
                        .values())
                .containsOnlyNulls();
    }

    /** Neither writer sees the other one: no item exists yet when the issue moves, and the sync still reads its old place. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNameNoWorkUnderTheRepositoryThatItLeavesDuringItsRegistration(boolean moveFirst) throws Exception {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var left = fixture.repository();
        var monitor = monitor(fixture.workspace(), left);
        reconcile(monitor, left);
        long issueId = mirroredIssue(left, 1, false);
        long nativeId = issues.findById(issueId).orElseThrow().getNativeId();
        var provider = providers.findById(left.providerId()).orElseThrow();
        var owner = new Fixture(
                connectedWorkspace(IdentityProviderType.GITHUB, provider.getServerUrl()),
                repository(provider, left.path() + "-renamed"));
        Runnable move = () -> assertThat(issues.moveToRepository(
                        left.providerId(),
                        nativeId,
                        "ISSUE",
                        1,
                        owner.repository().id(),
                        ScmItemEvents.ISSUE.value()))
                .isOne();
        Runnable register = () -> lifecycle.onMonitoringChanged(new RepositoryMonitoringChangedEvent(
                fixture.workspace().getId(), monitor.connectionId(), List.of(left.id())));

        var first = HeldTransaction.holdIn(transactions, jdbc, moveFirst ? move : register);
        var second = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> (moveFirst ? register : move).run()));
        first.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);
        reconcile(monitor(owner.workspace(), owner.repository()), owner.repository());

        assertThat(named(memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, repositoryItemId(fixture))))
                .isNull();
        assertThat(named(memberId(owner.workspace(), ScmItemEvents.ISSUE, issueId, repositoryItemId(owner))))
                .isEqualTo("#1 Mirrored issue");
    }

    /** Another workspace on the same instance that monitors the fixture's repository, so the row outlives either one. */
    private Workspace sharing(Fixture fixture, IdentityProviderType type) {
        var other = connectedWorkspace(
                type,
                providers
                        .findById(fixture.repository().providerId())
                        .orElseThrow()
                        .getServerUrl());
        monitor(other, fixture.repository());
        return other;
    }

    /** The item was written, and the erasure that waited for it removed it. */
    private void assertUnindexed(Workspace workspace, Place repository) {
        assertActive(
                workspace,
                items.findOnConnection(
                                workspace.getId(),
                                ScmItemEvents.REPOSITORY.value(),
                                repository.id(),
                                WorkspaceTestFixtures.sourceId(workspace.getId()))
                        .orElseThrow()
                        .getId(),
                false);
    }

    @Test
    void shouldRollBackTheRepositoryItemWithTheMonitorTransaction() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var monitor = monitor(fixture.workspace(), fixture.repository());

        transactions.executeWithoutResult(status -> {
            reconcile(monitor, fixture.repository());
            assertThat(repositoryItemIds(fixture)).hasSize(1);
            status.setRollbackOnly();
        });

        assertThat(repositoryItemIds(fixture)).isEmpty();
        assertThat(connectedNativeIds(monitor, fixture.repository()))
                .containsExactly(fixture.repository().nativeId());
    }

    @Test
    void shouldRegisterAndRestoreAnEmptyGitHubRepositoryWhenItsInstallationBindsIt() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var receivedAt = databaseTime();

        bindToInstallation(fixture, receivedAt);
        long itemId = repositoryItemId(fixture);
        assertActive(fixture.workspace(), itemId, true);
        bindToInstallation(fixture, receivedAt);
        assertThat(repositoryItemIds(fixture)).containsExactly(itemId);
        monitorService.removeAllRepositoriesFromMonitor(installationId(fixture.workspace()), false);
        assertActive(fixture.workspace(), itemId, false);
        bindToInstallation(fixture, databaseTime());
        assertThat(repositoryItemIds(fixture)).containsExactly(itemId);
        assertActive(fixture.workspace(), itemId, true);
    }

    private void bindToInstallation(Fixture fixture, Instant receivedAt) {
        var repository = fixture.repository();
        monitorService.ensureRepositoryAndMonitorFromSnapshot(
                installationId(fixture.workspace()),
                new InstallationRepository(repository.nativeId(), repository.path(), "empty", false),
                receivedAt);
    }

    private Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT clock_timestamp()", (row, number) -> row.getTimestamp(1).toInstant()));
    }

    @Test
    void shouldIgnoreARepositoryFromAnotherGitLabInstanceWhenThePathMatches() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        var foreignProvider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://" + UUID.randomUUID() + ".test"));
        var foreign = repository(foreignProvider, fixture.repository().path());
        var monitor = monitor(fixture.workspace(), fixture.repository());

        reconcile(monitor, fixture.repository());

        assertThat(repositoryItemIds(fixture)).hasSize(1);
        assertThat(items.findSource(fixture.workspace().getId(), ScmItemEvents.REPOSITORY.value(), foreign.id()))
                .isEmpty();
        jdbc.update(
                "UPDATE " + foreign.connectedTable() + " SET native_id=? WHERE id=?", foreign.nativeId(), monitor.id());
        reconcile(monitor, foreign);
        assertThat(items.findSource(fixture.workspace().getId(), ScmItemEvents.REPOSITORY.value(), foreign.id()))
                .isEmpty();
    }

    private Fixture fixture(IdentityProviderType type) {
        String url = type == IdentityProviderType.GITHUB ? "https://github.com" : "https://gitlab.example.test";
        var provider = providers
                .findByTypeAndServerUrl(type, url)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, url)));
        var workspace = connectedWorkspace(type, url);
        return new Fixture(workspace, repository(provider, workspace.getAccountLogin() + "/empty"));
    }

    private Workspace connectedWorkspace(IdentityProviderType type, String url) {
        String slug = "repo-item-" + UUID.randomUUID();
        if (type == IdentityProviderType.GITHUB) {
            long id = randomId();
            return WorkspaceTestFixtures.persistInstallationWorkspace(
                    workspaces,
                    connections,
                    WorkspaceTestFixtures.installationWorkspace(id, slug).withSlug(slug),
                    id);
        }
        return WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                url);
    }

    private Place repository(IdentityProvider provider, String path) {
        return StoredWorkFixtures.place(jdbc, provider, path, randomId(), "PUBLIC");
    }

    private Connected monitor(Workspace workspace, Place repository) {
        return connect(workspace, WorkspaceTestFixtures.connectionOf(workspace), repository);
    }

    private Connected connect(Workspace workspace, long connectionId, Place repository) {
        // The fixture names the host of the connection too, which can be another one than that of the repository.
        long hostOfConnection = WorkspaceTestFixtures.providerOf(workspace.getId(), connectionId);
        long id = StoredWorkFixtures.connect(
                jdbc,
                workspace.getId(),
                connectionId,
                new Place(
                        repository.gitHub(),
                        repository.id(),
                        hostOfConnection,
                        repository.nativeId(),
                        repository.path(),
                        repository.url()));
        return new Connected(id, workspace.getId(), connectionId);
    }

    /** What the workspace already takes through this connection. */
    private Connected connected(Workspace workspace, long connectionId, Place repository) {
        long id = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM " + repository.connectedTable()
                        + " WHERE workspace_id=? AND connection_id=? AND native_id=?",
                Long.class,
                workspace.getId(),
                connectionId,
                repository.nativeId()));
        return new Connected(id, workspace.getId(), connectionId);
    }

    private List<Long> connectedNativeIds(Connected monitor, Place repository) {
        return jdbc.queryForList(
                "SELECT native_id FROM " + repository.connectedTable() + " WHERE id=?", Long.class, monitor.id());
    }

    private void reconcile(Connected monitor, Place repository) {
        syncTargets.reconcileSyncTargetIdentity(monitor.id(), repository.nativeId(), repository.path());
    }

    private long mirroredPull(Place repository, int number) {
        return StoredWorkFixtures.work(jdbc, repository, true, number, "Mirrored pull request", null)
                .id();
    }

    private long mirroredIssue(Place repository, int number, boolean deleted) {
        var issue = StoredWorkFixtures.work(jdbc, repository, false, number, "Mirrored issue", null);
        if (deleted) StoredWorkFixtures.change(jdbc, issue, Map.of("deleted_at", Timestamp.from(Instant.now())));
        return issue.id();
    }

    private static String issueTable(Place repository) {
        return StoredWorkFixtures.workTable(repository.gitHub(), false);
    }

    private ScmEventPayload.PullRequestData payload(Place repository, long changeId) {
        return repository.gitHub()
                ? GitHubPayloads.pullRequestData(pulls.findById(changeId).orElseThrow())
                : GitLabPayloads.pullRequest(mergeRequests.findById(changeId).orElseThrow());
    }

    private void assign(long workId, long providerId) {
        String table = StoredWorkFixtures.workTable(jdbc, workId);
        String owner = table.substring(table.indexOf('.') + 1);
        jdbc.update(
                "INSERT INTO " + table + "_assignee(" + owner + "_id,user_id) VALUES (?,?)",
                workId,
                person(providerId));
    }

    private long person(long providerId) {
        long nativeId = randomId();
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                providerId,
                "person-" + nativeId));
    }

    private @Nullable String named(long itemId) {
        return jdbc.queryForObject("SELECT reference || ' ' || title FROM item WHERE id=?", String.class, itemId);
    }

    private long people(long itemId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM item_person WHERE item_id=?", Long.class, itemId));
    }

    private long memberId(Workspace workspace, ItemKind kind, long sourceId, long parentId) {
        var rows = jdbc.queryForList(
                "SELECT id FROM item WHERE workspace_id=? AND kind=? AND source_id=? AND parent_id=?"
                        + " AND removed_at IS NULL",
                Long.class,
                workspace.getId(),
                kind.value(),
                sourceId,
                parentId);
        assertThat(rows).hasSize(1);
        return Objects.requireNonNull(rows.getFirst());
    }

    private List<Long> repositoryItemIds(Fixture fixture) {
        return jdbc
                .queryForList(
                        "SELECT id FROM item WHERE workspace_id=? AND kind='scm.repository' AND source_id=?",
                        Long.class,
                        fixture.workspace().getId(),
                        fixture.repository().id())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private long repositoryItemId(Fixture fixture) {
        assertThat(repositoryItemIds(fixture)).hasSize(1);
        return repositoryItemIds(fixture).getFirst();
    }

    /**
     * A stored change brings its item up to date at the commit. It waits for a running end of the repository, and then it
     * lists nothing under it.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldListNoStoredChangeUnderARepositoryThatEndsMeanwhile(boolean endFirst) throws Exception {
        var fixture = fixture(IdentityProviderType.GITHUB);
        long issueId = mirroredIssue(fixture.repository(), 1, false);
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        long holder = repositoryItemId(fixture);
        long item = memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, holder);
        assertThat(named(item)).isEqualTo("#1 Mirrored issue");
        Runnable change = () -> jdbc.update("UPDATE github.issue SET title='Newer title' WHERE id=?", issueId);
        Runnable end = () -> items.remove(fixture.workspace().getId(), holder, Instant.now());

        var first = HeldTransaction.holdIn(transactions, jdbc, endFirst ? end : change);
        var second = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> (endFirst ? change : end).run()));
        first.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);

        assertActive(fixture.workspace(), holder, false);
        assertThat(named(item)).isNull();
    }

    /** A sync stores an assignee without an event while an event of the same issue is recorded. The item shows both. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldShowWhatASyncAndAnEventStoredOfOneIssue(boolean syncFirst) throws Exception {
        var fixture = fixture(IdentityProviderType.GITHUB);
        long issueId = mirroredIssue(fixture.repository(), 1, false);
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        long item = memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, repositoryItemId(fixture));
        Runnable sync = () -> assign(issueId, fixture.repository().providerId());
        Runnable event = () -> {
            jdbc.update("UPDATE github.issue SET title='Changed' WHERE id=?", issueId);
            publishChange(fixture.workspace(), issueId);
        };

        var first = HeldTransaction.holdIn(transactions, jdbc, syncFirst ? sync : event);
        var second = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> (syncFirst ? event : sync).run()));
        first.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);

        assertThat(named(item)).isEqualTo("#1 Changed");
        assertThat(people(item)).isOne();
    }

    /** The commit takes its items in one order, so two transactions that changed the same two issues both commit. */
    @Test
    void shouldFollowTwoIssuesThatTwoTransactionsChangedInOppositeOrder() throws Exception {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var works =
                List.of(mirroredIssue(fixture.repository(), 1, false), mirroredIssue(fixture.repository(), 2, false));
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        long holder = repositoryItemId(fixture);
        long provider = fixture.repository().providerId();
        var bothChanged = new CyclicBarrier(2);

        var writers =
                List.of(Map.entry(person(provider), works), Map.entry(person(provider), works.reversed())).stream()
                        .map(writer -> CompletableFuture.runAsync(
                                () -> transactions.executeWithoutResult(status -> {
                                    for (long work : writer.getValue())
                                        jdbc.update(
                                                "INSERT INTO github.issue_assignee(issue_id,user_id) VALUES (?,?)",
                                                work,
                                                writer.getKey());
                                    try {
                                        bothChanged.await(20, TimeUnit.SECONDS);
                                    } catch (Exception failure) {
                                        throw new IllegalStateException(failure);
                                    }
                                }),
                                Thread::startVirtualThread))
                        .toList();
        for (var writer : writers) writer.get(20, TimeUnit.SECONDS);

        for (long work : works)
            assertThat(people(memberId(fixture.workspace(), ScmItemEvents.ISSUE, work, holder)))
                    .isEqualTo(2);
    }

    private void publishChange(Workspace workspace, long issueId) {
        publisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                GitHubPayloads.issueData(issues.findByIdWithRepository(issueId).orElseThrow()),
                Set.of("title"),
                EventContext.forSync(workspace.getId(), null, IdentityProviderType.GITHUB, Instant.now())));
    }

    private void assertActive(Workspace workspace, long itemId, boolean active) {
        assertThat(jdbc.queryForObject(
                        "SELECT removed_at IS NULL FROM item WHERE workspace_id=? AND id=?",
                        Boolean.class,
                        workspace.getId(),
                        itemId))
                .isEqualTo(active);
    }

    private long installationId(Workspace workspace) {
        var config = connections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow()
                .getConfig();
        if (config instanceof GitHubAppConfig app) return Objects.requireNonNull(app.installationId());
        throw new IllegalStateException("Test workspace has no GitHub App connection");
    }

    private static long randomId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }

    private record Fixture(Workspace workspace, Place repository) {}

    private record Connected(long id, long workspaceId, long connectionId) {}
}
