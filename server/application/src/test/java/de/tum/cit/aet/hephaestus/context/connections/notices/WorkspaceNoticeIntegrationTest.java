package de.tum.cit.aet.hephaestus.context.connections.notices;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType.CREDENTIAL_REFUSED;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType.PROVIDER_SUSPENDED;
import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRequest;
import de.tum.cit.aet.hephaestus.context.actions.outbox.AgentActions;
import de.tum.cit.aet.hephaestus.context.actions.outbox.RestoreScope;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemQuery.Report;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.core.EventPublicationRegistry;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

class WorkspaceNoticeIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionRepository connections;

    private ConnectionProblemService problems;

    private ConnectionLifecycle lifecycle;

    private WorkspaceLifecycleService workspaces;

    @Autowired
    private WorkspaceNoticesPurgeContributor notices;

    private ConnectionNotices updates;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void callers(
            FixtureSql fixtures,
            ConnectionProblemService problems,
            ConnectionLifecycle lifecycle,
            ConnectionNotices updates,
            WorkspaceLifecycleService workspaces) {
        this.problems = fixtures.asWorkspaceCaller(problems);
        this.lifecycle = fixtures.asWorkspaceCaller(lifecycle);
        this.updates = fixtures.asWorkspaceCaller(updates);
        this.workspaces = fixtures.asWorkspaceCaller(workspaces);
    }

    @Autowired
    private NoticeRepository rows;

    @Autowired
    private AgentActions actions;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private WebTestClient http;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private EventPublicationRegistry publications;

    @Autowired
    private ApplicationEventPublisher events;

    private Workspace workspace;
    private Connection slack;

    @BeforeEach
    void setUp() {
        workspace = createWorkspace("notice-team", "Team", "team", AccountType.ORG, persistUser("owner"));
        slack = connectSlack("T1");
    }

    @Test
    void shouldShowOnlyTheProblemOfThisWorkspaceWhenManyPrivateMessagesWait() {
        var admin = persistUser("notice-admin");
        ensureMembership(workspace, admin, WorkspaceRole.ADMIN);
        var other = createWorkspace("notice-other", "Other", "other", AccountType.ORG, admin);
        String token = "mock-jwt-member-" + accountId(admin);
        for (int i = 0; i < 12; i++) {
            String key = UUID.randomUUID().toString();
            actions.enqueue(ActionRequest.keyedByIdempotency(
                    SlackMessageAdapter.NOTICE,
                    workspace.getId(),
                    key,
                    key,
                    JsonNodeFactory.instance
                            .objectNode()
                            .put("text", "My private question")
                            .put("name", "Taylor Example"),
                    new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.now()))));
            report(slack, CREDENTIAL_REFUSED, false);
        }

        var one = requests.measure(
                http,
                client -> get(client, workspace, token)
                        .expectStatus()
                        .isOk()
                        .expectBody(JsonNode.class)
                        .value(body -> {
                            assertThat(body.size()).isOne();
                            var row = body.get(0);
                            assertThat(row.propertyNames())
                                    .containsExactlyInAnyOrder("tool", "cause", "action", "repair", "openedAt");
                            assertThat(row.get("tool").asString()).isEqualTo("SLACK");
                            assertThat(row.get("cause").asString()).isEqualTo("CREDENTIAL_REFUSED");
                            assertThat(row.get("repair").asString())
                                    .isEqualTo("To replace the token, connect Slack again.");
                            assertThat(body.toString())
                                    .doesNotContain("My private question", "Taylor Example", "notice-admin");
                        }));
        get(http, other, token).expectStatus().isOk().expectBody().json("[]");
        assertThat(problems.repairs(other.getId())).doesNotContainKey(slack.getId());

        report(slack, CREDENTIAL_REFUSED, true);
        assertThat(list()).singleElement().satisfies(row -> {
            assertThat(row.closedAt()).isNotNull();
            assertThat(row.repair()).isNull();
        });
        // A sort by opening time alone would put the closed notice first.
        fixtureSql.transactionsOf(workspace.getId()).executeWithoutResult(tx -> {
            var current = connections
                    .findByIdAndWorkspaceId(slack.getId(), workspace.getId())
                    .orElseThrow();
            ConnectionFixtures.report(current, PROVIDER_SUSPENDED, Instant.now().minus(Duration.ofDays(1)));
        });
        updates.refresh(workspace.getId());
        var two = requests.measure(
                http,
                client -> get(client, workspace, token)
                        .expectStatus()
                        .isOk()
                        .expectBodyList(WorkspaceNoticeDTO.class)
                        .value(rows -> assertThat(rows)
                                .extracting(WorkspaceNoticeDTO::cause)
                                .containsExactly(PROVIDER_SUSPENDED, CREDENTIAL_REFUSED)));
        assertThat(two.statements()).isEqualTo(one.statements());
        var reads =
                two.sql().stream().filter(sql -> sql.contains("from notice ")).toList();
        assertThat(reads).hasSize(1);
        assertThat(plans.fullScans(reads)).isEmpty();
    }

    @Test
    void shouldRefuseMembersAndHideTheWorkspaceFromAnAdminOfAnotherOne() {
        var member = persistUser("notice-member");
        ensureMembership(workspace, member, WorkspaceRole.MEMBER);
        var outsider = persistUser("notice-outsider");
        createWorkspace("notice-outside", "Other", "outside", AccountType.ORG, outsider);
        report(slack, CREDENTIAL_REFUSED, false);

        get(http, workspace, "mock-jwt-member-" + accountId(member))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        get(http, workspace, "mock-jwt-member-" + accountId(outsider))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldKeepTheStoredNoticeWithoutARepairWhenTheToolIsOff() {
        var source = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://wiki.example.test", "wiki-team"));
        ConnectionFixtures.reachState(source, ConnectionState.ACTIVE);
        ConnectionFixtures.report(source, CREDENTIAL_REFUSED, Instant.now());
        connections.saveAndFlush(source);
        updates.refresh(workspace.getId());

        assertThat(list()).singleElement().satisfies(row -> {
            assertThat(row.tool()).isEqualTo(IntegrationKind.OUTLINE);
            assertThat(row.action()).isEqualTo(ConnectionProblemAction.REPLACE_TOKEN);
            assertThat(row.closedAt()).isNull();
            assertThat(row.repair()).isNull();
        });
    }

    @Test
    void shouldFillMissingNoticesRepairMissedRecoveriesAndIgnoreLateEvents() {
        problems.reportUnconfirmedWebhooks(slack.fencingToken(), workspace.getId(), Set.of(), false);
        updates.refresh(workspace.getId());
        assertThat(list()).isEmpty();
        report(slack, CREDENTIAL_REFUSED, false);
        var opened = list().getFirst();
        var old = new ConnectionProblemChangedEvent(
                slack.getId(),
                workspace.getId(),
                IntegrationKind.SLACK,
                CREDENTIAL_REFUSED,
                false,
                1,
                opened.openedAt());
        fixtureSql
                .transactionsOf(workspace.getId())
                .executeWithoutResult(tx -> notices.deleteBoundRows(workspace.getId()));
        assertThat(list()).isEmpty();
        transactions.executeWithoutResult(tx -> {
            var check = new NoticeUpdates.CheckDue();
            events.publishEvent(check);
            // Before commit the publication is still pending. Read the stored event through Modulith.
            assertThat(publications.findIncompletePublications())
                    .filteredOn(publication -> publication
                            .getTargetIdentifier()
                            .getValue()
                            .startsWith(NoticeUpdates.class.getName() + ".reconcile("))
                    .extracting(publication -> publication.getEvent())
                    .singleElement()
                    .isEqualTo(check)
                    .isNotSameAs(check);
        });
        assertThat(list()).containsExactly(opened);
        report(slack, CREDENTIAL_REFUSED, true);
        // The recovery did not reach the list.
        fixtureSql.transactionsOf(workspace.getId()).executeWithoutResult(tx -> {
            notices.deleteBoundRows(workspace.getId());
            rows.open(
                    workspace.getId(),
                    opened.tool().name(),
                    slack.getId(),
                    new Report(opened.cause(), opened.action(), 1, opened.openedAt()),
                    opened.openedAt());
        });
        assertThat(list()).containsExactly(withoutRepair(opened));
        updates.refresh(workspace.getId());
        var closed = list().getFirst();
        assertThat(closed.closedAt()).isNotNull();
        deliver(old);
        deliver(old);
        assertThat(list()).containsExactly(closed);
        report(slack, CREDENTIAL_REFUSED, false);
        assertThat(list())
                .singleElement()
                .satisfies(row -> assertThat(row.closedAt()).isNull());
    }

    @Test
    void shouldMatchTheReportedActionAndRevisionEvenWhenTheOpeningTimeDiffers() {
        report(slack, CREDENTIAL_REFUSED, false);
        var current = Objects.requireNonNull(fixtureSql
                .transactionsOf(workspace.getId())
                .execute(tx -> problems.holdAnnounced(workspace.getId())
                        .orElseThrow()
                        .getFirst()
                        .reports()
                        .getFirst()));
        Instant earlier = list().getFirst().openedAt().minusSeconds(1);
        replaceNotice(current, earlier);
        assertThat(list().getFirst().repair()).isNotBlank();
        replaceNotice(
                new Report(current.type(), ConnectionProblemAction.REPLACE_TOKEN, current.revision(), current.since()),
                earlier);
        assertThat(list().getFirst().repair()).isNull();
        replaceNotice(new Report(current.type(), current.action(), current.revision() - 1, current.since()), earlier);
        assertThat(list().getFirst().repair()).isNull();
    }

    private void replaceNotice(Report report, Instant openedAt) {
        fixtureSql.transactionsOf(workspace.getId()).executeWithoutResult(tx -> {
            notices.deleteBoundRows(workspace.getId());
            rows.open(workspace.getId(), slack.getKind().name(), slack.getId(), report, openedAt);
        });
    }

    @Test
    void shouldUseTheUnreadableTimeUntilANewTokenRestoresAccess() {
        ConnectionFixtures.storeToken(tokens, connections, workspace.getId(), IntegrationKind.SLACK, "first");
        var first = Instant.parse("2026-01-03T11:00:00Z");
        markUnreadable(first);
        updates.refresh(workspace.getId());
        var opened = list().getFirst();
        assertThat(opened.cause()).isEqualTo(ConnectionProblemType.CREDENTIAL_UNREADABLE);
        assertThat(opened.openedAt()).isEqualTo(first);
        updates.refresh(workspace.getId());
        assertThat(list()).containsExactly(opened);
        var next = first.plusSeconds(60);
        markUnreadable(next);
        assertThat(list()).containsExactly(withoutRepair(opened));
        updates.refresh(workspace.getId());
        assertThat(list()).singleElement().satisfies(row -> {
            assertThat(row.openedAt()).isEqualTo(next);
            assertThat(row.repair()).isNotBlank();
        });

        ConnectionFixtures.storeToken(tokens, connections, workspace.getId(), IntegrationKind.SLACK, "second");
        assertThat(list().getFirst().closedAt()).isNotNull();
    }

    private void markUnreadable(Instant since) {
        fixtureRows.update(
                "UPDATE connection SET credentials_reencryption_failed_at = ? WHERE workspace_id = ? AND id = ?",
                Timestamp.from(since),
                workspace.getId(),
                slack.getId());
    }

    @Test
    void shouldDropTheRemovalWhenRetentionEnds() {
        removeApp(Instant.now().plus(Duration.ofDays(7)));
        report(slack, PROVIDER_SUSPENDED, false);
        assertThat(list()).extracting(WorkspaceNoticeDTO::cause).containsExactly(CREDENTIAL_REFUSED);
        assertThat(list().getFirst().repair()).contains("same Slack workspace").doesNotContain("replace the token");
        // A restore can bring back an end whose retention period has already passed.
        var ended = connections
                .findByIdAndWorkspaceId(slack.getId(), workspace.getId())
                .orElseThrow();
        assertThat(lifecycle.endAgain(
                        ended,
                        new Cause("RESTORE", "SYSTEM", null, "restored", null),
                        Instant.now().minusSeconds(1),
                        false))
                .isTrue();
        assertThat(problems.repairs(workspace.getId())).doesNotContainKey(slack.getId());
        updates.refresh(workspace.getId());
        assertThat(list()).isEmpty();
    }

    @Test
    void shouldWithholdTheOldRepairWhenAnotherConnectionIsActive() {
        removeApp(Instant.now().plus(Duration.ofDays(7)));
        var ended = list().getFirst();
        assertThat(ended.repair()).isNotBlank();
        connectSlack("T2");
        assertThat(list()).containsExactly(withoutRepair(ended));
    }

    @Test
    void shouldDropTheRemovalOnErasureAndIgnoreTheOldConnectionThereafter() {
        removeApp(Instant.now().plus(Duration.ofDays(7)));
        disconnectRemovedApp();
        assertThat(erasures.eraseDue(workspace.getId(), slack.getId())).isEqualTo(ConnectionErasures.Outcome.DONE);
        assertThat(problems.repairs(workspace.getId())).doesNotContainKey(slack.getId());
        assertThat(list()).isEmpty();
        lifecycle.requireNothingToErase(workspace.getId(), IntegrationKind.SLACK, "T2");
        var replacement = connectSlack("T2");
        problems.reportEnded(slack.getId(), workspace.getId());
        assertThat(list()).isEmpty();
        report(replacement, CREDENTIAL_REFUSED, false);
        var current = list().getFirst();
        fixtureSql.transactionsOf(workspace.getId()).executeWithoutResult(tx -> {
            var source = problems.holdAnnounced(workspace.getId()).orElseThrow().getFirst();
            assertThat(source.connectionId()).isEqualTo(replacement.getId());
            // PostgreSQL keeps microseconds.
            assertThat(current.openedAt())
                    .isCloseTo(
                            Objects.requireNonNull(source.reports().getFirst().since()), within(1, ChronoUnit.MICROS));
            owners.ofWorkspaceJob(workspace.getId());
            assertThat(rows.hold(workspace.getId()))
                    .extracting(Notice::connectionId)
                    .containsExactly(replacement.getId());
        });
        report(slack, CREDENTIAL_REFUSED, true);
        assertThat(list()).containsExactly(current);
        var race = meetings.meet(refreshWithLocks(), Tx.running(() -> {
            ConnectionFixtures.end(lifecycle, replacement);
            return true;
        }));
        assertThat(race.secondWaited()).isTrue();
        assertThat(list()).isEmpty();
        assertThat(problems.repairs(workspace.getId())).doesNotContainKey(replacement.getId());
    }

    @Test
    void shouldUpdateBothToolsWhenTwoConnectionsReportAtTheSameTime() {
        var gitlab = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.com", 42L, null));
        ConnectionFixtures.reachState(gitlab, ConnectionState.ACTIVE);
        var stored = connections.save(gitlab);
        var race = meetings.meet(
                Tx.stopping(
                        () -> {
                            report(slack, CREDENTIAL_REFUSED, false);
                            return true;
                        },
                        "SELECT id FROM connection WHERE id ="),
                Tx.running(() -> {
                    report(stored, PROVIDER_SUSPENDED, false);
                    return true;
                }));
        assertThat(race.secondWaited()).isTrue();
        assertThat(list())
                .extracting(WorkspaceNoticeDTO::cause)
                .containsExactlyInAnyOrder(CREDENTIAL_REFUSED, PROVIDER_SUSPENDED);
    }

    @Test
    void shouldDropOpenAndClosedNoticesOnPurgeAndIgnoreLaterRepair() {
        report(slack, PROVIDER_SUSPENDED, false);
        report(slack, PROVIDER_SUSPENDED, true);
        report(slack, CREDENTIAL_REFUSED, false);
        assertThat(list()).hasSize(2);
        var race = meetings.meet(
                refreshWithLocks(), Tx.running(() -> purgeIdle(workspaces, workspace.getWorkspaceSlug())));
        assertThat(race.secondWaited()).isTrue();
        updates.refresh(workspace.getId());
        assertThat(list()).isEmpty();
    }

    @Test
    void shouldHoldTheConnectionUntilTheFirstInsertCommits() {
        report(slack, CREDENTIAL_REFUSED, false);
        fixtureSql
                .transactionsOf(workspace.getId())
                .executeWithoutResult(tx -> notices.deleteBoundRows(workspace.getId()));
        var race = meetings.meet(refreshWithLocks(), Tx.running(() -> {
            report(slack, CREDENTIAL_REFUSED, true);
            return true;
        }));
        assertThat(race.secondWaited()).isTrue();
        assertThat(list())
                .singleElement()
                .satisfies(row -> assertThat(row.closedAt()).isNotNull());
    }

    @Test
    void shouldOpenOneNoticeWhenTwoRefreshesSeeTheSameMissingRow() {
        report(slack, CREDENTIAL_REFUSED, false);
        var original = list().getFirst();
        fixtureSql
                .transactionsOf(workspace.getId())
                .executeWithoutResult(tx -> notices.deleteBoundRows(workspace.getId()));
        var race = meetings.meet(refreshWithLocks(), refreshWithLocks());
        assertThat(race.secondWaited()).isFalse();
        assertThat(list()).containsExactly(original);
    }

    @Test
    void shouldReadTheCurrentProblemsOnResumeAndIgnoreALateResumeDuringAnotherPause() {
        report(slack, CREDENTIAL_REFUSED, false);
        var open = list().getFirst();
        var slug = workspace.getWorkspaceSlug();
        workspaces.suspendWorkspace(slug);
        report(slack, CREDENTIAL_REFUSED, true);
        assertThat(list()).containsExactly(withoutRepair(open));
        workspaces.resumeWorkspace(slug);
        var closed = list().getFirst();
        assertThat(closed.closedAt()).isNotNull();
        var retry = new WorkspaceResumedEvent(workspace.getId());
        deliver(retry);
        assertThat(list()).containsExactly(closed);

        workspaces.suspendWorkspace(slug);
        report(slack, CREDENTIAL_REFUSED, false);
        deliver(retry);
        assertThat(list()).containsExactly(closed);
    }

    @Test
    void shouldSkipPersonalSpacesForEventsAndTheRegularCheck() {
        long space = PersonalSpaceFixtures.insert(jdbc, accountId(persistUser("notice-person")));
        var connection = ConnectionFixtures.slack(space, new SlackConfig("TP", "Personal"));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        var stored = connections.save(connection);
        problems.report(stored.getId(), space, CREDENTIAL_REFUSED, false);
        assertThat(notices.list(space)).isEmpty();
        updates.refresh(space);
        assertThat(notices.list(space)).isEmpty();
    }

    /** As the publisher delivers it: after the commit, in the organization of the publisher. */
    private void deliver(Object event) {
        transactions.executeWithoutResult(tx -> events.publishEvent(event));
    }

    private Tx<Boolean> refreshWithLocks() {
        return Tx.stopping(
                () -> {
                    updates.refresh(workspace.getId());
                    return true;
                },
                "from notice ");
    }

    private void removeApp(Instant expiry) {
        var removal = new ProviderUninstalls.Report("APP_UNINSTALLED", "removed", "Slack removed the app");
        lifecycle.recordRefusedCredential(workspace.getId(), slack.fencingToken(), removal, expiry);
        problems.reportEnded(slack.getId(), workspace.getId());
        assertThat(list())
                .singleElement()
                .satisfies(row -> assertThat(row.closedAt()).isNull());
    }

    private void disconnectRemovedApp() {
        var ended = connections
                .findByIdAndWorkspaceId(slack.getId(), workspace.getId())
                .orElseThrow();
        lifecycle.disconnect(
                ended, new Cause("DISCONNECT", "SYSTEM", null, "disconnect", null), mock(ConnectionStrategy.class));
    }

    private Connection connectSlack(String team) {
        var connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig(team, team));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.save(connection);
    }

    private void report(Connection source, ConnectionProblemType cause, boolean recovered) {
        problems.report(source.getId(), workspace.getId(), cause, recovered);
    }

    private static WorkspaceNoticeDTO withoutRepair(WorkspaceNoticeDTO notice) {
        return new WorkspaceNoticeDTO(
                notice.tool(), notice.cause(), notice.action(), notice.openedAt(), notice.closedAt(), null);
    }

    private List<WorkspaceNoticeDTO> list() {
        return notices.list(workspace.getId());
    }

    private static WebTestClient.ResponseSpec get(WebTestClient client, Workspace target, String token) {
        return client.get()
                .uri("/workspaces/{workspaceSlug}/notices", target.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }
}
