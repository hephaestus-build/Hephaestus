package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.RunStatistics;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** A disconnect is never refused because a review runs, and the review stores no check after it. */
class ReviewDuringDisconnectIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private RunStatistics statistics;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient sql;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ApplicationEventPublisher events;

    private Scenario base;
    private long workspace;
    private IntegrationKind connected = IntegrationKind.GITHUB;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        base = data.scenario();
        workspace = Objects.requireNonNull(base.workspace().getId());
        // The runtime answers from the rows, as in production.
        when(runtime.activeJobIds(anyLong(), any()))
                .thenAnswer(call -> statistics.activeRunsOf(call.getArgument(0), call.getArgument(1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB", "SLACK", "OUTLINE"})
    void shouldStopTheRunningReviewsOfADisconnectedToolAndKeepNoResultOfThem(IntegrationKind kind) {
        connect(kind);
        var early = running(workOf(kind));
        var late = running(workOf(kind));
        var other = running(workOfAnotherTool(kind));
        storeCheck(early);
        assertThat(checks(early)).isOne();

        ConnectionFixtures.disconnect(lifecycle, erasures, connection(), byAnAdmin(), anyStrategy());

        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection().getEraseAfter()).isNull();
        assertThat(state(early)).isEqualTo(tuple("CANCELLED", true));
        assertThat(state(late)).isEqualTo(tuple("CANCELLED", true));
        assertThatThrownBy(() -> storeCheck(late)).isInstanceOf(IllegalArgumentException.class);
        assertThat(checks(early)).isZero();
        assertThat(checks(late)).isZero();
        assertGoesOn(other);
    }

    /**
     * Access ends first, and the data can stay longer: seven days after a removal in Slack, or until an erasure that
     * failed succeeds.
     */
    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB", "SLACK", "OUTLINE"})
    void shouldStoreNoResultOnceTheAccessEndedWhileTheDataStillWaitsForItsErasure(IntegrationKind kind) {
        connect(kind);
        var late = running(workOf(kind));
        var other = running(workOfAnotherTool(kind));

        if (IntegrationKind.SLACK.equals(kind))
            lifecycle.recordRefusedCredential(
                    workspace,
                    connection().fencingToken(),
                    new ProviderUninstalls.Report(
                            "APP_UNINSTALLED", UUID.randomUUID().toString(), "Slack reported that the app was removed"),
                    Instant.now().plus(Duration.ofDays(7)));
        else lifecycle.disconnect(connection(), byAnAdmin(), anyStrategy());

        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection().getEraseAfter()).as("the erasure waits").isNotNull();
        var refusal = catchThrowable(() -> storeCheck(late));
        assertThat(checks(late)).as("checks stored after the access ended").isZero();
        assertThat(refusal).isInstanceOf(IllegalArgumentException.class);
        assertGoesOn(other);
    }

    /** This end sets no date for an erasure, and it closes the workspace. */
    @Test
    void shouldStoreNoResultOnceTheAppIsUninstalledAtGitHub() {
        connect(IntegrationKind.GITHUB);
        var late = running(workOf(IntegrationKind.GITHUB));
        var other = running(workOfAnotherTool(IntegrationKind.GITHUB));

        uninstall();

        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection().getEraseAfter()).as("no erasure follows").isNull();
        assertThat(state(late)).isEqualTo(tuple("CANCELLED", true));
        sql.sql("UPDATE workspace SET status='ACTIVE',closing_at=NULL WHERE id=:id")
                .param("id", workspace)
                .update();
        assertThatThrownBy(() -> storeCheck(late)).isInstanceOf(IllegalArgumentException.class);
        assertThat(checks(late)).isZero();
        assertGoesOn(other);
    }

    /** The copy goes with the connection. The rows that it deletes name the reviews and the quotes that end. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEndWhatRestsOnADiscussionWhenItsCopyGoes(boolean uninstalled) {
        connect(IntegrationKind.GITHUB);
        var discussion = discussion();
        var review = running(discussion);
        var other = running(workOfAnotherTool(IntegrationKind.GITHUB));
        storeCheck(other);
        long item = Objects.requireNonNull(discussion.item().getId());
        // The other review also quotes the discussion. A stored quote never moves to another item.
        assertThat(sql.sql("""
                INSERT INTO evidence SELECT (jsonb_populate_record(e, jsonb_build_object(
                    'id',gen_random_uuid(),'ordinal',e.ordinal+100,'item_id',CAST(:item AS bigint)))).*
                FROM evidence e WHERE e.quote IS NOT NULL
                  AND e.check_id IN (SELECT id FROM review_check WHERE review_id=:review)
                """)
                        .param("item", item)
                        .param("review", other.review().getId())
                        .update())
                .isPositive();

        if (uninstalled) uninstall();
        else ConnectionFixtures.disconnect(lifecycle, erasures, connection(), byAnAdmin(), anyStrategy());

        assertThat(state(review)).isEqualTo(tuple("CANCELLED", true));
        assertThat(count("github.discussion", item)).isZero();
        assertThat(count("item_connection", item)).isZero();
        // An uninstall keeps the results until their retention, as for other work.
        if (!uninstalled)
            assertThat(count("(SELECT item_id FROM evidence WHERE quote IS NOT NULL) quoted", item))
                    .isZero();
    }

    private Scenario discussion() {
        var source = connection();
        var discussion = data.onOtherWork(base, new ItemKind(ItemKind.GITHUB_DISCUSSION), randomId(), source.getId());
        OrganizationJobs.workspace(workspace)
                .run(() -> sql.sql("""
                INSERT INTO github.discussion(workspace_id,connection_id,id,item_id,number,title,body,category_id,category,
                    answerable,closed,created_at,updated_at,observed_at,url)
                VALUES (:workspace,:connection,'D',:item,8,'Plan','Words','C','Ideas',false,false,now(),now(),now(),
                    'https://github.com/plans/site/discussions/8')
                """)
                        .param("workspace", workspace)
                        .param("connection", source.getId())
                        .param("item", discussion.item().getId())
                        .update());
        return discussion;
    }

    private void uninstall() {
        lifecycle.record(
                workspace,
                IntegrationKind.GITHUB,
                connection().getId(),
                Objects.requireNonNull(connection().getProviderAccountId()),
                "PROVIDER_UNINSTALLED",
                UUID.randomUUID().toString(),
                "GitHub reported the installation was deleted");
    }

    private int count(String rows, long item) {
        return OrganizationJobs.workspace(workspace)
                .call(() -> sql.sql("SELECT count(*) FROM " + rows + " WHERE item_id=:item")
                        .param("item", item)
                        .query(Integer.class)
                        .single());
    }

    @Test
    void shouldStopBeforeCommitAndLeaveTheNextReviewAloneAfterReconnect() {
        connect(IntegrationKind.SLACK);
        var review = running(workOf(IntegrationKind.SLACK));
        var active = connection();
        var ended = new ConnectionLifecycleEvent.Deactivated(
                active.getId(), workspace, IntegrationKind.SLACK, active.getLifecycleGeneration() + 1, true);
        transactions.executeWithoutResult(tx -> {
            lifecycle.recordRefusedCredential(
                    workspace,
                    active.fencingToken(),
                    new ProviderUninstalls.Report(
                            "APP_UNINSTALLED", UUID.randomUUID().toString(), "Removed"),
                    Instant.now().plus(Duration.ofDays(7)));
            assertThat(state(review)).isEqualTo(tuple("CANCELLED", true));
            events.publishEvent(ended);
            assertThat(state(review)).isEqualTo(tuple("CANCELLED", true));
        });

        ConnectionFixtures.connect(lifecycle, connection());
        var next = running(workOf(IntegrationKind.SLACK));
        transactions.executeWithoutResult(tx -> events.publishEvent(ended));
        assertGoesOn(next);
    }

    @Test
    void shouldLeaveTheReviewsRunningWhenAnotherConnectionOfTheToolTakesOver() {
        connect(IntegrationKind.GITHUB);
        var review = running(workOf(IntegrationKind.GITHUB));

        lifecycle.replace(
                connection(),
                new Cause(
                        "REPLACED_BY_INSTALL", "SYSTEM", null, UUID.randomUUID().toString(), null),
                connection().getId());

        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertGoesOn(review);
    }

    private void assertGoesOn(ReviewAdmissionData.Pending review) {
        assertThat(state(review)).isEqualTo(tuple("RUNNING", false));
        storeCheck(review);
        assertThat(checks(review)).isOne();
    }

    private void connect(IntegrationKind kind) {
        connected = kind;
        String name = UUID.randomUUID().toString();
        switch (kind.name()) {
            case "GITHUB" -> WorkspaceTestFixtures.connectGitHubApp(connections, base.workspace(), randomId());
            case "GITLAB" ->
                WorkspaceTestFixtures.connectGitLab(connections, base.workspace(), "https://" + name + ".example.test");
            case "SLACK" -> active(ConnectionFixtures.slack(workspace, new SlackConfig(name, name, null)));
            case "OUTLINE" ->
                active(new Connection(workspace, kind, new OutlineConfig("https://" + name + ".example.test", name)));
            default -> throw new IllegalArgumentException("No review reads work of " + kind);
        }
        if (IntegrationKind.GITHUB.equals(kind) || IntegrationKind.GITLAB.equals(kind)) {
            var url = connection().getConfig().sourceServer(kind).orElseThrow().value();
            var provider = providers
                    .findByTypeAndServerUrl(kind.scmProviderType(), url)
                    .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(kind.scmProviderType(), url)));
            var link = new Identity();
            link.setAccount(base.account());
            link.setServerId(Objects.requireNonNull(provider.getId()));
            link.setProviderUserKey(Long.toString(randomId()));
            identities.saveAndFlush(link);
        }
    }

    private void active(Connection connection) {
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
    }

    /** The one that the test connected. The scenario has its own GitHub connection before it. */
    private Connection connection() {
        return connections.findByWorkspaceId(workspace).stream()
                .filter(connection -> connection.getKind().equals(connected))
                .max(Comparator.comparing(Connection::getId))
                .orElseThrow();
    }

    private static Cause byAnAdmin() {
        return Cause.byAccount("DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null);
    }

    /** The disconnect reads from it only that this server runs the integration. This context runs no Outline. */
    private static ConnectionStrategy anyStrategy() {
        return mock(ConnectionStrategy.class);
    }

    private static ItemKind workOf(IntegrationKind kind) {
        return new ItemKind(
                switch (kind.family()) {
                    case MESSAGING -> "slack.thread";
                    case DOCUMENTATION -> "outline.document";
                    default -> kind.equals(IntegrationKind.GITLAB) ? "gitlab.merge_request" : "github.pull_request";
                });
    }

    private static ItemKind workOfAnotherTool(IntegrationKind kind) {
        return workOf(IntegrationKind.SLACK.equals(kind) ? IntegrationKind.GITHUB : IntegrationKind.SLACK);
    }

    private ReviewAdmissionData.Pending running(ItemKind kind) {
        var source = connection();
        return running(data.onOtherWork(
                base, kind, randomId(), kind.equals(workOf(source.getKind())) ? source.getId() : null));
    }

    private ReviewAdmissionData.Pending running(Scenario work) {
        var pending = admissions.pending(
                work, Instant.now(), Objects.requireNonNull(base.account().getId()));
        admissions.running(pending);
        assertThat(statistics.activeRunsOf(workspace, pending.review().getId()))
                .as("the review has an open run")
                .hasSize(1);
        return pending;
    }

    /** Stores a check as the run of the review does. */
    private void storeCheck(ReviewAdmissionData.Pending pending) {
        admissions.admit(pending, admissions.candidate(pending, CheckOutcome.NOT_MET));
    }

    private int checks(ReviewAdmissionData.Pending pending) {
        return sql.sql("SELECT COUNT(*) FROM review_check WHERE review_id=:id")
                .param("id", pending.review().getId())
                .query(Integer.class)
                .single();
    }

    /** The status of the review, and whether it was told to stop. */
    private Tuple state(ReviewAdmissionData.Pending pending) {
        return sql.sql("SELECT status,cancel_requested FROM review WHERE id=:id")
                .param("id", pending.review().getId())
                .query((row, number) -> tuple(row.getString(1), row.getBoolean(2)))
                .single();
    }

    private static long randomId() {
        return ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE);
    }
}
