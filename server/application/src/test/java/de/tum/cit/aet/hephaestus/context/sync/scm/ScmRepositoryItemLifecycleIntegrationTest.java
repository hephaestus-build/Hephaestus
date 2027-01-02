package de.tum.cit.aet.hephaestus.context.sync.scm;

import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.change;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.connect;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.place;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.work;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.workTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ReadableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.StoredPayloads;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class ScmRepositoryItemLifecycleIntegrationTest extends BaseIntegrationTest {
    private static final String GITLAB = "https://gitlab.example.test";

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private ScmWorkItemIndex index;

    @Autowired
    private IntegrationManifestRegistry manifests;

    @Autowired
    private ScmRepositoryItemLifecycle lifecycle;

    @Autowired
    private ScmItemQueryRepository items;

    @Autowired
    private ScmWorkspaceContentEraser eraser;

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private InstallationRepositoryMonitors installationMonitors;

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
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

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

        long pullId = work(fixtureRows, fixture.repository(), true, 1, "First pull request", null)
                .id();
        commit(
                fixture.workspace(),
                () -> publisher.publishEvent(new ScmDomainEvent.PullRequestCreated(
                        new StoredPayloads(stored).change(pullId),
                        EventContext.forSync(fixture.workspace().getId(), null, type, Instant.now()))));

        assertThat(repositoryItemIds(fixture)).containsExactly(itemId);
        long change = memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, itemId);
        assertThat(fixtureRows.queryForList(
                        "SELECT connection_id FROM item_connection WHERE workspace_id=? AND item_id=?",
                        Long.class,
                        fixture.workspace().getId(),
                        change))
                .containsExactly(monitor.connectionId());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void twoWebhookDeliveriesAndSyncRecordOnePushAndNoEdit(IdentityProviderType type) {
        var fixture = fixture(type);
        var workspace = fixture.workspace().getId();
        var monitor = monitor(fixture.workspace(), fixture.repository());
        reconcile(monitor, fixture.repository());
        var pull = work(fixtureRows, fixture.repository(), true, 1, "Change", null);
        var sync = EventContext.forSync(workspace, null, type, Instant.now());
        commit(
                fixture.workspace(),
                () -> publisher.publishEvent(
                        new ScmDomainEvent.PullRequestCreated(new StoredPayloads(stored).change(pull.id()), sync)));

        var head = "c".repeat(40);
        change(fixtureRows, pull, Map.of("head_sha", head));
        var key = ScmEventIdentity.push(pull.id(), "b".repeat(40), head);
        for (var delivery : List.of("first", "second", "sync")) {
            var context = delivery.equals("sync")
                    ? sync
                    : new EventContext(
                            UUID.randomUUID(),
                            Instant.now(),
                            workspace,
                            null,
                            DataSource.WEBHOOK,
                            "synchronize",
                            delivery,
                            type);
            commit(fixture.workspace(), () -> {
                var data = new StoredPayloads(stored).change(pull.id());
                publisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(data, Set.of("headRefOid"), context));
                publisher.publishEvent(new ScmDomainEvent.PullRequestSynchronized(data, context.withSourceKey(key)));
            });
        }
        // A delayed opening can see the pushed head. It cannot open the same item again.
        commit(
                fixture.workspace(),
                () -> publisher.publishEvent(
                        new ScmDomainEvent.PullRequestCreated(new StoredPayloads(stored).change(pull.id()), sync)));
        long item = selectedWork(workspace, pull.id()).getFirst();
        assertThat(fixtureRows.queryForList(
                        "SELECT name FROM item_event WHERE workspace_id=? AND item_id=?",
                        String.class,
                        workspace,
                        item))
                .containsExactlyInAnyOrder("opened", "new_version");
    }

    /** A declared event that no path reports fails here, and so does one that two paths record twice. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRecordEachDeclaredEventOnceWhenTheWebhookAndTheSyncReportIt(IdentityProviderType type) {
        var fixture = fixture(type);
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        var payloads = new StoredPayloads(stored);
        boolean gitHub = type == IdentityProviderType.GITHUB;
        var at = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var ended = Timestamp.from(at);

        var asked = work(fixtureRows, fixture.repository(), true, 1, "Change", null);
        var merged = work(fixtureRows, fixture.repository(), true, 2, "Merged", null);
        var closed = work(fixtureRows, fixture.repository(), true, 3, "Closed", null);
        for (long pull : List.of(asked.id(), merged.id(), closed.id()))
            bothReport(fixture, type, context -> new ScmDomainEvent.PullRequestCreated(payloads.change(pull), context));
        bothReport(
                fixture,
                type,
                context -> new ScmDomainEvent.PullRequestReady(
                        payloads.change(asked.id()),
                        context.withSourceKey(ScmEventIdentity.transition(asked.id(), "ready", at))));
        bothReport(
                fixture,
                type,
                context -> new ScmDomainEvent.PullRequestDrafted(
                        payloads.change(asked.id()),
                        context.withSourceKey(ScmEventIdentity.transition(asked.id(), "draft", at))));
        change(fixtureRows, asked, Map.of("title", "Another title"));
        bothReport(
                fixture,
                type,
                context ->
                        new ScmDomainEvent.PullRequestUpdated(payloads.change(asked.id()), Set.of("title"), context));
        change(fixtureRows, asked, Map.of("title", "A title that no event named"));
        bothReport(
                fixture,
                type,
                context -> new ScmDomainEvent.PullRequestUpdated(payloads.change(asked.id()), Set.of(), context));
        String head = "c".repeat(40);
        change(fixtureRows, asked, Map.of("head_sha", head));
        bothReport(
                fixture,
                type,
                context -> new ScmDomainEvent.PullRequestSynchronized(
                        payloads.change(asked.id()),
                        context.withSourceKey(ScmEventIdentity.push(asked.id(), "b".repeat(40), head))));
        bothReport(
                fixture,
                type,
                context -> new ScmDomainEvent.PullRequestReviewRequested(
                        payloads.change(asked.id()),
                        null,
                        at,
                        context.withSourceKey(ScmEventIdentity.request(asked.id(), "review_requested", true, 7, at))));
        bothReport(
                fixture,
                type,
                context -> new ScmDomainEvent.PullRequestReviewRequestRemoved(
                        payloads.change(asked.id()),
                        null,
                        context.withSourceKey(ScmEventIdentity.request(asked.id(), "request_removed", true, 7, at))));
        if (gitHub) {
            bothReport(
                    fixture,
                    type,
                    context -> new ScmDomainEvent.PullRequestChecksCompleted(
                            payloads.change(asked.id()),
                            at,
                            context.withSourceKey(ScmEventIdentity.checks(asked.id(), head, "runs"))));
            long review = Objects.requireNonNull(fixtureRows.queryForObject(
                    """
                    INSERT INTO github.review(native_id, server_id, pull_request_id, state, is_dismissed, submitted_at)
                    VALUES (?, ?, ?, 'APPROVED', FALSE, ?) RETURNING id
                    """, Long.class, 420_005L, fixture.repository().serverId(), asked.id(), ended));
            Function<Boolean, ScmEventPayload.ReviewData> told = dismissed -> new ScmEventPayload.ReviewData(
                    review,
                    420_005,
                    null,
                    StoredReview.State.APPROVED,
                    dismissed,
                    null,
                    null,
                    true,
                    asked.id(),
                    at,
                    null,
                    fixture.repository().id());
            bothReport(fixture, type, context -> new ScmDomainEvent.ReviewSubmitted(told.apply(false), context));
            bothReport(fixture, type, context -> new ScmDomainEvent.ReviewDismissed(told.apply(true), context));
        }
        change(
                fixtureRows,
                merged,
                gitHub
                        ? Map.of("state", "MERGED", "merged", true, "merged_at", ended, "closed_at", ended)
                        : Map.of("state", "merged", "merged_at", ended));
        bothReport(
                fixture, type, context -> new ScmDomainEvent.PullRequestMerged(payloads.change(merged.id()), context));
        change(fixtureRows, closed, Map.of("state", gitHub ? "CLOSED" : "closed", "closed_at", ended));
        bothReport(
                fixture,
                type,
                context -> new ScmDomainEvent.PullRequestClosed(payloads.change(closed.id()), false, context));
        var reopened = at.plusSeconds(1);
        change(fixtureRows, closed, Map.of("state", gitHub ? "OPEN" : "opened"));
        bothReport(
                fixture,
                type,
                context -> new ScmDomainEvent.PullRequestReopened(
                        payloads.change(closed.id()),
                        context.withSourceKey(ScmEventIdentity.transition(closed.id(), "reopened", reopened))));

        var issue = work(fixtureRows, fixture.repository(), false, 4, "Issue", null);
        bothReport(fixture, type, context -> new ScmDomainEvent.IssueCreated(payloads.issue(issue.id()), context));
        change(fixtureRows, issue, Map.of("title", "Another issue"));
        bothReport(
                fixture,
                type,
                context -> new ScmDomainEvent.IssueUpdated(payloads.issue(issue.id()), Set.of("title"), context));
        change(fixtureRows, issue, Map.of("state", gitHub ? "CLOSED" : "closed", "closed_at", ended));
        bothReport(fixture, type, context -> new ScmDomainEvent.IssueClosed(payloads.issue(issue.id()), null, context));
        bothReport(fixture, type, context -> new ScmDomainEvent.IssueDeleted(issue.id(), context));

        for (var kind : List.of(
                gitHub ? ScmItemEvents.PULL_REQUEST : ScmItemEvents.MERGE_REQUEST,
                gitHub ? ScmItemEvents.ISSUE : ScmItemEvents.WORK_ITEM)) {
            var recorded = fixtureRows.queryForList(
                    """
                    SELECT e.item_id || ' ' || e.name FROM item_event e
                    JOIN item i ON i.workspace_id=e.workspace_id AND i.id=e.item_id
                    WHERE e.workspace_id=? AND i.kind=?
                    """, String.class, fixture.workspace().getId(), kind.value());
            assertThat(recorded).as("one event of each occasion").doesNotHaveDuplicates();
            assertThat(recorded.stream()
                            .map(row -> EventType.of(row.substring(row.indexOf(' ') + 1)))
                            .collect(Collectors.toSet()))
                    .as("the events that %s declares", kind.value())
                    .isEqualTo(manifests.kind(kind).orElseThrow().events().keySet());
        }
    }

    /** The webhook, its second delivery and the sync report one event, each in a transaction of its own. */
    private void bothReport(
            Fixture fixture, IdentityProviderType type, Function<EventContext, ScmDomainEvent.ContextualEvent> event) {
        var workspace = fixture.workspace().getId();
        for (var delivery : List.of("first", "second"))
            commit(
                    fixture.workspace(),
                    () -> publisher.publishEvent(event.apply(new EventContext(
                            UUID.randomUUID(),
                            Instant.now(),
                            workspace,
                            null,
                            DataSource.WEBHOOK,
                            "reported",
                            delivery,
                            type))));
        commit(
                fixture.workspace(),
                () -> publisher.publishEvent(event.apply(EventContext.forSync(workspace, null, type, Instant.now()))));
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
                        .findById(fixture.repository().serverId())
                        .orElseThrow()
                        .getServerUrl());
        var otherMonitor = monitor(other, fixture.repository());

        reconcile(otherMonitor, fixture.repository());

        long holder =
                connectedPlace(other.getId(), WorkspaceTestFixtures.sourceId(other.getId()), fixture.repository());
        long pullItem = memberId(other, ScmItemEvents.PULL_REQUEST, pullId, holder);
        long issueItem = memberId(other, ScmItemEvents.ISSUE, issueId, holder);
        assertThat(selectedWork(other.getId(), deletedId)).isEmpty();
        assertThat(selectedWork(fixture.workspace().getId(), pullId)).isEmpty();

        reconcile(monitor, fixture.repository());
        reconcile(otherMonitor, fixture.repository());

        memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, repositoryItemId(fixture));
        assertThat(memberId(other, ScmItemEvents.PULL_REQUEST, pullId, holder)).isEqualTo(pullItem);
        assertThat(memberId(other, ScmItemEvents.ISSUE, issueId, holder)).isEqualTo(issueItem);
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM item_event WHERE workspace_id IN (?, ?)",
                        Long.class,
                        fixture.workspace().getId(),
                        other.getId()))
                .isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNotIndexMirroredWorkWhenTheWorkspaceHasNoConnectionToItsProvider(IdentityProviderType type) {
        var fixture = fixture(type);
        fixtureRows.update(
                "UPDATE " + fixture.repository().table() + " SET visibility='PRIVATE' WHERE id=?",
                fixture.repository().id());
        mirroredPull(fixture.repository(), 1);
        mirroredIssue(fixture.repository(), 2, false);
        var unrelated = type == IdentityProviderType.GITHUB ? IdentityProviderType.GITLAB : IdentityProviderType.GITHUB;
        var stranger =
                connectedWorkspace(unrelated, unrelated == IdentityProviderType.GITHUB ? "https://github.com" : GITLAB);

        reconcile(monitor(stranger, fixture.repository()), fixture.repository());

        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM item WHERE workspace_id=?", Long.class, stranger.getId()))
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
        assign(pullId, fixture.repository());
        reconcile(monitor, fixture.repository());
        long holder = repositoryItemId(fixture);
        long pullItem = memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, holder);
        long deletedItem = memberId(fixture.workspace(), ScmItemEvents.ISSUE, deletedId, holder);
        String name = type == IdentityProviderType.GITLAB ? "!1 Mirrored pull request" : "#1 Mirrored pull request";
        assertThat(named(fixture, pullItem)).isEqualTo(name);
        assertThat(assignees(fixture, pullItem)).isOne();

        OrganizationJobs.workspace(fixture.workspace().getId()).run(() -> syncTargets.removeSyncTarget(monitor.id()));
        assertActive(fixture.workspace(), holder, false);
        assertThat(named(fixture, pullItem)).isNull();
        assertThat(assignees(fixture, pullItem)).isZero();
        long issueId = mirroredIssue(fixture.repository(), 2, false);
        assertThat(selectedWork(fixture.workspace().getId(), issueId)).isEmpty();
        transactions.executeWithoutResult(status -> {
            publisher.publishEvent(new ScmDomainEvent.IssueDeleted(
                    deletedId, EventContext.forSync(fixture.workspace().getId(), null, type, Instant.now())));
            fixtureRows.update(
                    "DELETE FROM " + workTable(fixture.repository().gitHub(), false) + " WHERE id=?", deletedId);
        });
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());

        assertThat(repositoryItemIds(fixture)).containsExactly(holder);
        assertActive(fixture.workspace(), holder, true);
        assertThat(memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, holder))
                .isEqualTo(pullItem);
        assertThat(named(fixture, pullItem))
                .as("the tool reported no change, and the work has its name again")
                .isEqualTo(name);
        assertThat(assignees(fixture, pullItem)).isOne();
        assertThat(named(fixture, memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, holder)))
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
                        .findById(fixture.repository().serverId())
                        .orElseThrow()
                        .getServerUrl());
        reconcile(monitor(other, fixture.repository()), fixture.repository());
        long otherItemId =
                connectedPlace(other.getId(), WorkspaceTestFixtures.sourceId(other.getId()), fixture.repository());

        OrganizationJobs.workspace(fixture.workspace().getId()).run(() -> syncTargets.removeSyncTarget(monitor.id()));

        assertActive(fixture.workspace(), itemId, false);
        assertActive(other, otherItemId, true);
        assertThat(isStored(fixture.repository())).isTrue();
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
        choose(fixture.workspace(), itemId);
        var other = connectedWorkspace(
                type,
                providers
                        .findById(fixture.repository().serverId())
                        .orElseThrow()
                        .getServerUrl());
        reconcile(monitor(other, fixture.repository()), fixture.repository());

        if (type == IdentityProviderType.GITHUB) {
            fixtureSql
                    .asWorkspaceCaller(monitorService)
                    .removeRepositoryMonitorsForInstallation(
                            fixture.workspace().getId(),
                            WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                            installationId(fixture.workspace()),
                            List.of(new RepositoryRemoval(
                                    fixture.repository().nativeId(),
                                    fixture.repository().path())));
        } else {
            fixtureSql
                    .asWorkspaceCaller(monitorService)
                    .removeRepositoryFromMonitor(
                            fixture.workspace().getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                            fixture.repository().path());
        }

        assertActive(fixture.workspace(), itemId, type == IdentityProviderType.GITLAB);
        assertThat(isChosen(itemId)).isFalse();
        assertThat(isStored(fixture.repository())).isTrue();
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
            fixtureSql
                    .asWorkspaceCaller(monitorService)
                    .removeRepositoryMonitorsForInstallation(
                            fixture.workspace().getId(),
                            WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                            installationId(fixture.workspace()),
                            List.of(new RepositoryRemoval(
                                    fixture.repository().nativeId(),
                                    fixture.repository().path())));
        } else {
            fixtureSql
                    .asWorkspaceCaller(monitorService)
                    .removeRepositoryFromMonitor(
                            fixture.workspace().getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                            fixture.repository().path());
            assertThat(isStored(fixture.repository())).isTrue();
            var stopped = fixtureSql
                    .asWorkspaceCaller(stoppedProjects)
                    .getStoppedProjects(
                            fixture.workspace().getId(),
                            WorkspaceTestFixtures.sourceId(fixture.workspace().getId()));
            assertThat(stopped)
                    .singleElement()
                    .satisfies(project -> assertThat(project.itemId()).isEqualTo(itemId));
            // A GitLab Stop announces a change too: count from the removal on.
            changesBefore = monitoringChanges(fixture);
            fixtureSql
                    .asWorkspaceCaller(stoppedProjects)
                    .removeStoppedProject(
                            fixture.workspace().getId(),
                            WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                            fixture.repository().nativeId(),
                            stopped.getFirst().receipt());
        }

        assertActive(fixture.workspace(), itemId, false);
        assertThat(isStored(fixture.repository())).isFalse();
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
        reconcile(monitorOf(other, repository), repository);
        long otherItemId = connectedPlace(other.getId(), WorkspaceTestFixtures.sourceId(other.getId()), repository);
        assertActive(fixture.workspace(), itemId, true);

        fixtureSql
                .asWorkspaceCaller(monitorService)
                .removeDeletedRepository(
                        space, WorkspaceTestFixtures.sourceId(space), repository.serverId(), repository.nativeId());

        assertActive(fixture.workspace(), itemId, false);
        // GitHub tells each workspace itself.
        assertActive(other, otherItemId, true);
    }

    /** The two orders are the tool's row before the item, and the item before the tool's row. */
    @ParameterizedTest
    @CsvSource({"GITHUB,true", "GITHUB,false", "GITLAB,true", "GITLAB,false"})
    void shouldForgetTheReviewChoiceInAnyOrderOfTheEndSoTheRepositoryComesBackUnchosen(
            IdentityProviderType type, boolean rowFirst) {
        var fixture = fixture(type);
        long space = fixture.workspace().getId();
        var repository = fixture.repository();
        var monitor = monitor(fixture.workspace(), repository);
        reconcile(monitor, repository);
        long itemId = repositoryItemId(fixture);
        var other = sharing(fixture, type);
        reconcile(monitorOf(other, repository), repository);
        long otherItemId = connectedPlace(other.getId(), WorkspaceTestFixtures.sourceId(other.getId()), repository);
        choose(fixture.workspace(), itemId);
        choose(other, otherItemId);

        if (rowFirst) {
            stop(monitor, repository);
        } else {
            transactions.executeWithoutResult(status -> {
                lifecycle.onWithdrawn(new RepositoryWithdrawnFromWorkspaceEvent(
                        space, monitor.connectionId(), List.of(repository.id())));
                fixtureRows.update("DELETE FROM " + repository.connectedTable() + " WHERE id=?", monitor.id());
            });
        }

        assertActive(fixture.workspace(), itemId, false);
        assertThat(isChosen(itemId)).isFalse();
        assertThat(isChosen(otherItemId)).isTrue();

        reconcile(monitor(fixture.workspace(), repository), repository);
        assertActive(fixture.workspace(), itemId, true);
        assertThat(isChosen(itemId)).isFalse();
        choose(fixture.workspace(), itemId);
        assertThat(isChosen(itemId)).isTrue();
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
        choose(fixture.workspace(), holder);

        stop(first, repository);

        assertActive(fixture.workspace(), holder, true);
        assertThat(isChosen(holder)).isTrue();
        assertThat(named(fixture, issue)).isEqualTo("#1 Mirrored issue");
        assertThat(fixtureRows.queryForList(
                        "SELECT connection_id FROM item_connection WHERE workspace_id=? AND item_id=?",
                        Long.class,
                        space,
                        issue))
                .containsExactly(second.connectionId());
        assertThatThrownBy(() -> access.authorize(
                        space,
                        first.connectionId(),
                        stored.repository(repository.id()).orElseThrow()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        denied -> assertThat(denied.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));

        stop(second, repository);

        assertActive(fixture.workspace(), holder, false);
        assertThat(isChosen(holder)).isFalse();
        assertThat(named(fixture, issue)).isNull();
    }

    /** A stopped GitLab project keeps its item. Its review choice goes when the last connection stops it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheReviewChoiceUntilTheLastConnectionStopsAGitLabProject(boolean retainSecond) {
        var fixture = fixture(IdentityProviderType.GITLAB);
        var repository = fixture.repository();
        var first = monitor(fixture.workspace(), repository);
        reconcile(first, repository);
        var second = secondMonitor(fixture);
        reconcile(second, repository);
        long itemId = repositoryItemId(fixture);
        choose(fixture.workspace(), itemId);

        stopRetained(first, repository);

        assertActive(fixture.workspace(), itemId, true);
        assertThat(isChosen(itemId)).isTrue();

        if (retainSecond) stopRetained(second, repository);
        else stop(second, repository);

        assertActive(fixture.workspace(), itemId, true);
        assertThat(isChosen(itemId)).isFalse();
    }

    /**
     * The sync still reads that the repository is monitored, while a stop removes the monitor and has not committed. The
     * sync does not wait for it, so it cannot write with its old answer: it is refused, and the next one finds no monitor.
     */
    @Test
    void shouldNotBringBackARepositoryThatStoppedAfterTheSyncFoundItMonitored() throws Exception {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var repository = fixture.repository();
        var monitor = monitor(fixture.workspace(), repository);
        reconcile(monitor, repository);
        long holder = repositoryItemId(fixture);

        var stop = HeldTransaction.holdIn(transactions, jdbc, () -> {
            stop(monitor, repository);
        });
        var sync = CompletableFuture.runAsync(OrganizationJobs.capture(() -> confirm(monitor, repository)));
        stop.commitAfter(sync);
        assertThatThrownBy(() -> sync.get(20, TimeUnit.SECONDS))
                .hasCauseInstanceOf(PessimisticLockingFailureException.class);
        assertActive(fixture.workspace(), holder, false);
        confirm(monitor, repository);

        assertActive(fixture.workspace(), holder, false);
    }

    private Monitor secondMonitor(Fixture fixture) {
        boolean gitHub = fixture.repository().gitHub();
        var second = new Connection(
                fixture.workspace().getId(),
                gitHub ? IntegrationKind.GITHUB : IntegrationKind.GITLAB,
                gitHub ? new GitHubAppConfig(randomId(), null) : new GitLabConfig(GITLAB, randomId(), null));
        ConnectionFixtures.confirmRoot(second, new Connection.Root(randomId(), AccountType.ORG, "second", null));
        ConnectionFixtures.reachState(second, ConnectionState.ACTIVE);
        long connection =
                Objects.requireNonNull(connections.saveAndFlush(second).getId());
        var repository = fixture.repository();
        return monitor(fixture.workspace(), connection, repository);
    }

    private void stop(Monitor monitor, Place repository) {
        transactions.executeWithoutResult(status -> {
            fixtureRows.update("DELETE FROM " + repository.connectedTable() + " WHERE id=?", monitor.id());
            confirm(monitor, repository);
        });
    }

    private void stopRetained(Monitor monitor, Place repository) {
        transactions.executeWithoutResult(status -> {
            fixtureRows.update("DELETE FROM " + repository.connectedTable() + " WHERE id=?", monitor.id());
            lifecycle.onMonitoringChanged(new RepositoryMonitoringChangedEvent(
                    monitor.workspaceId(), monitor.connectionId(), List.of(repository.id()), true));
        });
    }

    private void confirm(Monitor monitor, Place repository) {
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

        fixtureSql
                .asWorkspaceCaller(monitorService)
                .removeRepositoryFromMonitor(
                        fixture.workspace().getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                        fixture.repository().path());

        assertThat(monitoredId(monitor, fixture.repository())).isEmpty();
        assertThat(fixtureSql
                        .asWorkspaceCaller(stops)
                        .find(fixture.workspace().getId())
                        .orElseThrow()
                        .excludes(fixture.repository().nativeId()))
                .isTrue();
        assertThat(isStored(fixture.repository())).isTrue();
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
                providers.findById(stopped.serverId()).orElseThrow(),
                fixture.workspace().getAccountLogin() + "/sibling");
        reconcile(monitor(fixture.workspace(), sibling), sibling);
        long siblingItem = connectedPlace(
                fixture.workspace().getId(),
                WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                sibling);
        assertThat(fixtureSql
                        .asWorkspaceCaller(scope)
                        .repositories(fixture.workspace().getId()))
                .containsKeys(holder, siblingItem);
        access.authorize(
                fixture.workspace().getId(),
                WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                stored.repository(stopped.id()).orElseThrow());

        fixtureSql
                .asWorkspaceCaller(monitorService)
                .removeRepositoryFromMonitor(
                        fixture.workspace().getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                        stopped.path());

        assertThat(fixtureSql
                        .asWorkspaceCaller(scope)
                        .repositories(fixture.workspace().getId()))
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
        assertThat(isStored(stopped)).isTrue();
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

        var recording = hold(
                fixture.workspace(),
                () -> index.onPullRequest(new ScmDomainEvent.PullRequestCreated(
                        new StoredPayloads(stored).change(pullId),
                        EventContext.forSync(fixture.workspace().getId(), null, type, Instant.now()))));
        var erasure = CompletableFuture.runAsync(OrganizationJobs.capture(
                () -> fixtureSql.asWorkspaceCaller(eraser).eraseWorkspaceScmMirror(leaving.getId())));
        recording.commitAfter(erasure);
        erasure.get(20, TimeUnit.SECONDS);

        assertActive(fixture.workspace(), repositoryItemId(fixture), true);
        // Recording an event for one workspace must not index the shared repository in another.
        assertThat(places(leaving.getId(), fixture.repository())).isEmpty();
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

        var indexing = hold(
                leaving,
                () -> lifecycle.onMonitoringChanged(new RepositoryMonitoringChangedEvent(
                        leaving.getId(),
                        WorkspaceTestFixtures.sourceId(leaving.getId()),
                        List.of(fixture.repository().id()))));
        var erasure = CompletableFuture.runAsync(OrganizationJobs.capture(
                () -> fixtureSql.asWorkspaceCaller(eraser).eraseWorkspaceScmMirror(leaving.getId())));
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
        if (newWork) assign(pullId, fixture.repository());
        Runnable sync = newWork
                ? () -> lifecycle.onMonitoringChanged(new RepositoryMonitoringChangedEvent(
                        fixture.workspace().getId(),
                        monitor.connectionId(),
                        List.of(fixture.repository().id())))
                : () -> assign(pullId, fixture.repository());
        Runnable end = () -> WorkFixtures.withdraw(fixture.workspace().getId(), monitor.connectionId(), holder);

        var first = hold(fixture.workspace(), endFirst ? end : sync);
        var second = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> commit(fixture.workspace(), endFirst ? sync : end)));
        first.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);

        // A sync of a repository that the workspace still monitors brings an ended import back.
        boolean back = newWork && endFirst;
        long pullItem = back
                ? memberId(fixture.workspace(), ScmItemEvents.PULL_REQUEST, pullId, holder)
                : selectedWork(fixture.workspace().getId(), pullId).getFirst();
        assertActive(fixture.workspace(), holder, back);
        assertThat(named(fixture, pullItem)).isEqualTo(back ? "#1 Mirrored pull request" : null);
        assertThat(assignees(fixture, pullItem)).isEqualTo(back ? 1 : 0);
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
                        OrganizationJobs.capture(() -> commit(fixture.workspace(), () -> {
                            fixtureRows.update("UPDATE github.issue SET title='Changed' WHERE id=?", work);
                            try {
                                bothChanged.await(20, TimeUnit.SECONDS);
                            } catch (Exception failure) {
                                throw new IllegalStateException(failure);
                            }
                            publishChange(fixture.workspace(), work);
                        })),
                        Thread::startVirtualThread))
                .toList();
        for (var event : events) event.get(20, TimeUnit.SECONDS);

        for (long work : works) {
            long item = memberId(fixture.workspace(), ScmItemEvents.ISSUE, work, holder);
            assertThat(named(fixture, item)).endsWith(" Changed");
            assertThat(fixtureRows.queryForObject("SELECT count(*) FROM item_event WHERE item_id=?", Long.class, item))
                    .isOne();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            authored_text_erased=true                     | true
            authored_text_erased=true                     | false
            confidential=true,deleted_at=now()            | true
            confidential=true,deleted_at=now()            | false
            """)
    void shouldNameNoWorkThatIsErasedOrHiddenWhileItsTitleChanges(String change, boolean changeFirst) throws Exception {
        var fixture = fixture(IdentityProviderType.GITLAB);
        long issueId = mirroredIssue(fixture.repository(), 1, false);
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        long item = memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, repositoryItemId(fixture));
        Runnable hide = () -> fixtureRows.update("UPDATE gitlab.issue SET " + change + " WHERE id=?", issueId);
        Runnable rename = () -> fixtureRows.update("UPDATE gitlab.issue SET title='Newer title' WHERE id=?", issueId);

        var first = hold(fixture.workspace(), changeFirst ? hide : rename);
        var second = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> commit(fixture.workspace(), changeFirst ? rename : hide)));
        first.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);

        assertThat(named(fixture, item)).isNull();
    }

    @Test
    void shouldMatchTheRepositoryOfTheSelectedPullRequestAfterARename() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        long space = fixture.workspace().getId();
        var current = fixture.repository();
        var previous = repository(providers.findById(current.serverId()).orElseThrow(), current.path() + "-before");
        var monitor = monitor(fixture.workspace(), current);
        var root = StoredWorkFixtures.selectPlace(space, monitor.connectionId(), current.id());
        var change = work(fixtureRows, current, true, 1, "After", null);
        var stale = work(fixtureRows, previous, true, 1, "Before", null);
        fixtureRows.update("UPDATE github.pull_request SET native_id=? WHERE id=?", change.nativeId(), stale.id());
        StoredWorkFixtures.selectWork(space, root.itemId(), change.id());

        OrganizationJobs.workspace(space).run(() -> {
            assertThat(items.ofWork(space, new Long[] {stale.id()})).isEmpty();
            var nodes = items.ofWork(space, new Long[] {change.id(), stale.id()});
            assertThat(nodes).extracting(ScmItemQueryRepository.Node::getRowId).containsExactly(change.id());
            assertThat(nodes)
                    .allSatisfy(node -> assertThat(node.getRepositoryId()).isEqualTo(current.id()));
        });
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
        var provider = providers.findById(left.serverId()).orElseThrow();
        var owner = new Fixture(
                connectedWorkspace(IdentityProviderType.GITHUB, provider.getServerUrl()),
                repository(provider, left.path() + "-renamed"));
        Runnable move = () -> assertThat(fixtureRows.update(
                        "UPDATE github.issue SET repository_id=? WHERE id=?",
                        owner.repository().id(),
                        issueId))
                .isOne();
        Runnable register = () -> lifecycle.onMonitoringChanged(new RepositoryMonitoringChangedEvent(
                fixture.workspace().getId(), monitor.connectionId(), List.of(left.id())));

        var first = hold(fixture.workspace(), moveFirst ? move : register);
        var second = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> commit(fixture.workspace(), moveFirst ? register : move)));
        first.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);
        reconcile(monitor(owner.workspace(), owner.repository()), owner.repository());

        assertThat(named(
                        fixture,
                        memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, repositoryItemId(fixture))))
                .isNull();
        assertThat(named(owner, memberId(owner.workspace(), ScmItemEvents.ISSUE, issueId, repositoryItemId(owner))))
                .isEqualTo("#1 Mirrored issue");
    }

    /** Another workspace on the same instance that monitors the fixture's repository, so the row outlives either one. */
    private Workspace sharing(Fixture fixture, IdentityProviderType type) {
        var other = connectedWorkspace(
                type,
                providers
                        .findById(fixture.repository().serverId())
                        .orElseThrow()
                        .getServerUrl());
        monitor(other, fixture.repository());
        return other;
    }

    /** The item was written, and the erasure that waited for it removed it. */
    private void assertUnindexed(Workspace workspace, Place repository) {
        assertThat(places(workspace.getId(), repository)).singleElement().satisfies(item -> {
            assertActive(workspace, item, false);
            assertThat(fixtureRows.queryForList(
                            "SELECT connection_id FROM item_connection WHERE workspace_id=? AND item_id=?",
                            Long.class,
                            workspace.getId(),
                            item))
                    .isEmpty();
        });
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
        assertThat(monitoredId(monitor, fixture.repository()))
                .contains(fixture.repository().nativeId());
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
        fixtureSql
                .asWorkspaceCaller(monitorService)
                .removeAllRepositoriesFromMonitor(
                        fixture.workspace().getId(),
                        WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                        installationId(fixture.workspace()),
                        false);
        assertActive(fixture.workspace(), itemId, false);
        bindToInstallation(fixture, databaseTime());
        assertThat(repositoryItemIds(fixture)).containsExactly(itemId);
        assertActive(fixture.workspace(), itemId, true);
    }

    private void bindToInstallation(Fixture fixture, Instant receivedAt) {
        var repository = fixture.repository();
        installationMonitors.ensureRepositoryAndMonitorFromSnapshot(
                fixture.workspace().getId(),
                WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                installationId(fixture.workspace()),
                new InstallationRepository(
                        repository.nativeId(),
                        repository.path(),
                        repository.path().substring(repository.path().lastIndexOf('/') + 1),
                        false),
                receivedAt);
    }

    private Instant databaseTime() {
        return Objects.requireNonNull(fixtureRows.queryForObject(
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
        assertThat(places(fixture.workspace().getId(), foreign)).isEmpty();
        fixtureRows.update(
                "UPDATE " + foreign.connectedTable() + " SET native_id=? WHERE id=?", foreign.nativeId(), monitor.id());
        reconcile(monitor, foreign);
        assertThat(places(fixture.workspace().getId(), foreign)).isEmpty();
    }

    private Fixture fixture(IdentityProviderType type) {
        String url = type == IdentityProviderType.GITHUB ? "https://github.com" : GITLAB;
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
        return place(fixtureRows, provider, path, randomId(), "PUBLIC");
    }

    private Monitor monitor(Workspace workspace, Place repository) {
        return monitor(workspace, WorkspaceTestFixtures.sourceId(workspace.getId()), repository);
    }

    private Monitor monitor(Workspace workspace, long connectionId, Place repository) {
        return new Monitor(
                connect(fixtureRows, workspace.getId(), connectionId, repository), workspace.getId(), connectionId);
    }

    private Monitor monitorOf(Workspace workspace, Place repository) {
        long connectionId = WorkspaceTestFixtures.sourceId(workspace.getId());
        long id = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM " + repository.connectedTable()
                        + " WHERE workspace_id=? AND connection_id=? AND native_id=?",
                Long.class,
                workspace.getId(),
                connectionId,
                repository.nativeId()));
        return new Monitor(id, workspace.getId(), connectionId);
    }

    /** The id of the repository that the tool gives, which the monitor names. Empty without the monitor. */
    private Optional<Long> monitoredId(Monitor monitor, Place repository) {
        return fixtureRows
                .query(
                        "SELECT native_id FROM " + repository.connectedTable() + " WHERE id=?",
                        (row, number) -> row.getLong(1),
                        monitor.id())
                .stream()
                .findFirst();
    }

    private boolean isStored(Place repository) {
        return stored.repository(repository.id()).isPresent();
    }

    /** The job or the request of the workspace that stores these changes. */
    private void commit(Workspace workspace, Runnable changes) {
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> transactions.executeWithoutResult(status -> changes.run()));
    }

    private HeldTransaction hold(Workspace workspace, Runnable changes) {
        return OrganizationJobs.workspace(workspace.getId())
                .call(() -> HeldTransaction.holdIn(transactions, jdbc, changes));
    }

    private void reconcile(Monitor monitor, Place repository) {
        OrganizationJobs.workspace(monitor.workspaceId())
                .run(() -> syncTargets.reconcileSyncTargetIdentity(
                        monitor.id(), repository.nativeId(), repository.path()));
    }

    /** A pull request without head or base: indexing must not need a version. */
    private long mirroredPull(Place repository, int number) {
        var pull = work(fixtureRows, repository, true, number, "Mirrored pull request", null);
        fixtureRows.update("UPDATE " + pull.table() + " SET base_sha=NULL, head_sha=NULL WHERE id=?", pull.id());
        return pull.id();
    }

    private long mirroredIssue(Place repository, int number, boolean deleted) {
        var issue = work(fixtureRows, repository, false, number, "Mirrored issue", null);
        if (deleted) fixtureRows.update("UPDATE " + issue.table() + " SET deleted_at=now() WHERE id=?", issue.id());
        return issue.id();
    }

    private void assign(long workId, Place repository) {
        String table = workTable(fixtureRows, workId);
        fixtureRows.update(
                "INSERT INTO " + table + "_assignee(" + table.substring(table.indexOf('.') + 1)
                        + "_id,user_id) VALUES (?,?)",
                workId,
                person(repository.serverId()));
    }

    private long person(long serverId) {
        long nativeId = randomId();
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                serverId,
                "person-" + nativeId));
    }

    private static final String LISTED_WORK = ReadableItems.NATIVE_WORK + """
            JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
            JOIN item root ON root.workspace_id=i.workspace_id AND root.id=c.parent_item_id AND root.removed_at IS NULL
            JOIN\s""" + ScmItemQueryRepository.PLACES + """
             place ON place.server_id=root.server_id AND place.kind=root.kind
                AND CAST(place.native_id AS text)=root.native_id AND place.id=w.repository_id
            """;

    private @Nullable String named(Fixture fixture, long itemId) {
        return fixtureRows
                .queryForList(
                        "SELECT DISTINCT w.reference || ' ' || w.title " + LISTED_WORK
                                + " WHERE i.workspace_id=? AND i.id=? AND i.removed_at IS NULL AND w.title IS NOT NULL",
                        String.class,
                        fixture.workspace().getId(),
                        itemId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    private void choose(Workspace workspace, long repositoryItemId) {
        fixtureRows.update(
                "INSERT INTO review_scope_repository(workspace_id,item_id) VALUES (?,?)",
                workspace.getId(),
                repositoryItemId);
    }

    private boolean isChosen(long repositoryItemId) {
        return Boolean.TRUE.equals(fixtureRows.queryForObject(
                "SELECT EXISTS (SELECT FROM review_scope_repository WHERE item_id=?)",
                Boolean.class,
                repositoryItemId));
    }

    private long assignees(Fixture fixture, long itemId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(DISTINCT person.user_id) " + LISTED_WORK
                        + " CROSS JOIN " + ReadableItems.PARTICIPANTS
                        + " person WHERE i.workspace_id=? AND i.id=? AND i.removed_at IS NULL AND person.role='ASSIGNEE'",
                Long.class,
                fixture.workspace().getId(),
                itemId));
    }

    private List<Long> selectedWork(long workspaceId, long rowId) {
        String table = workTable(fixtureRows, rowId);
        return fixtureRows
                .queryForList(
                        "SELECT i.id FROM item i JOIN " + table
                                + " w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id"
                                + " WHERE i.workspace_id=? AND i.kind=? AND w.id=?",
                        Long.class,
                        workspaceId,
                        table.equals("gitlab.issue") ? ItemKind.GITLAB_WORK_ITEM : table,
                        rowId)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private long memberId(Workspace workspace, ItemKind kind, long rowId, long parentId) {
        var ids = selectedWork(workspace.getId(), rowId);
        assertThat(ids).hasSize(1);
        var id = ids.getFirst();
        assertThat(fixtureRows.queryForList("""
                SELECT DISTINCT i.kind FROM item i JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
                WHERE i.workspace_id=? AND i.id=? AND c.parent_item_id=? AND i.removed_at IS NULL
                """, String.class, workspace.getId(), id, parentId))
                .singleElement()
                .satisfies(selected -> assertThat(new ItemKind(selected).isChange())
                        .isEqualTo(kind.equals(ScmItemEvents.PULL_REQUEST)));
        return id;
    }

    private long connectedPlace(long workspaceId, long connectionId, Place place) {
        var ids = places(workspaceId, place);
        assertThat(ids).hasSize(1);
        assertThat(fixtureRows.queryForList(
                        "SELECT connection_id FROM item_connection WHERE workspace_id=? AND item_id=?",
                        Long.class,
                        workspaceId,
                        ids.getFirst()))
                .contains(connectionId);
        return ids.getFirst();
    }

    private List<Long> places(long workspaceId, Place place) {
        return fixtureRows
                .queryForList(
                        "SELECT id FROM item WHERE workspace_id=? AND server_id=? AND kind=? AND native_id=?",
                        Long.class,
                        workspaceId,
                        place.serverId(),
                        place.table(),
                        Long.toString(place.nativeId()))
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private List<Long> repositoryItemIds(Fixture fixture) {
        return places(fixture.workspace().getId(), fixture.repository());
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
        var monitor = monitor(fixture.workspace(), fixture.repository());
        reconcile(monitor, fixture.repository());
        long holder = repositoryItemId(fixture);
        long item = memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, holder);
        assertThat(named(fixture, item)).isEqualTo("#1 Mirrored issue");
        Runnable change = () -> fixtureRows.update("UPDATE github.issue SET title='Newer title' WHERE id=?", issueId);
        Runnable end = () -> WorkFixtures.withdraw(fixture.workspace().getId(), monitor.connectionId(), holder);

        var first = hold(fixture.workspace(), endFirst ? end : change);
        var second = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> commit(fixture.workspace(), endFirst ? change : end)));
        first.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);

        assertActive(fixture.workspace(), holder, false);
        assertThat(named(fixture, item)).isNull();
    }

    /** A sync stores an assignee without an event while an event of the same issue is recorded. The item shows both. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldShowWhatASyncAndAnEventStoredOfOneIssue(boolean syncFirst) throws Exception {
        var fixture = fixture(IdentityProviderType.GITHUB);
        long issueId = mirroredIssue(fixture.repository(), 1, false);
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        long item = memberId(fixture.workspace(), ScmItemEvents.ISSUE, issueId, repositoryItemId(fixture));
        Runnable sync = () -> assign(issueId, fixture.repository());
        Runnable event = () -> {
            fixtureRows.update("UPDATE github.issue SET title='Changed' WHERE id=?", issueId);
            publishChange(fixture.workspace(), issueId);
        };

        var first = hold(fixture.workspace(), syncFirst ? sync : event);
        var second = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> commit(fixture.workspace(), syncFirst ? event : sync)));
        first.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);

        assertThat(named(fixture, item)).isEqualTo("#1 Changed");
        assertThat(assignees(fixture, item)).isOne();
    }

    /** The commit takes its items in one order, so two transactions that changed the same two issues both commit. */
    @Test
    void shouldFollowTwoIssuesThatTwoTransactionsChangedInOppositeOrder() throws Exception {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var works =
                List.of(mirroredIssue(fixture.repository(), 1, false), mirroredIssue(fixture.repository(), 2, false));
        reconcile(monitor(fixture.workspace(), fixture.repository()), fixture.repository());
        long holder = repositoryItemId(fixture);
        long provider = fixture.repository().serverId();
        var bothChanged = new CyclicBarrier(2);

        var writers =
                List.of(Map.entry(person(provider), works), Map.entry(person(provider), works.reversed())).stream()
                        .map(writer -> CompletableFuture.runAsync(
                                OrganizationJobs.capture(() -> commit(fixture.workspace(), () -> {
                                    for (long work : writer.getValue())
                                        fixtureRows.update(
                                                "INSERT INTO github.issue_assignee(issue_id,user_id) VALUES (?,?)",
                                                work,
                                                writer.getKey());
                                    try {
                                        bothChanged.await(20, TimeUnit.SECONDS);
                                    } catch (Exception failure) {
                                        throw new IllegalStateException(failure);
                                    }
                                })),
                                Thread::startVirtualThread))
                        .toList();
        for (var writer : writers) writer.get(20, TimeUnit.SECONDS);

        for (long work : works)
            assertThat(assignees(fixture, memberId(fixture.workspace(), ScmItemEvents.ISSUE, work, holder)))
                    .isEqualTo(2);
    }

    private void publishChange(Workspace workspace, long issueId) {
        publisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                new StoredPayloads(stored).issue(issueId),
                Set.of("title"),
                EventContext.forSync(workspace.getId(), null, IdentityProviderType.GITHUB, Instant.now())));
    }

    private void assertActive(Workspace workspace, long itemId, boolean active) {
        assertThat(fixtureRows.queryForObject(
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

    private record Monitor(long id, long workspaceId, long connectionId) {}
}
