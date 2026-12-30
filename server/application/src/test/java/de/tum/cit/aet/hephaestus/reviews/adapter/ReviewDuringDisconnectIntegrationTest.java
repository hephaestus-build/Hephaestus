package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeQueryAdapter;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunStatistics;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
import org.springframework.web.server.ResponseStatusException;

/** A disconnect is never refused because a review runs, and the review stores no result after it. */
class ReviewDuringDisconnectIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ResultStore store;

    @Autowired
    private ReviewJobRepository jobRows;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private ReviewRuntimeRepository runtimeRows;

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
    private JdbcClient sql;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ApplicationEventPublisher events;

    private Scenario base;
    private long workspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        base = data.scenario();
        workspace = Objects.requireNonNull(base.workspace().getId());
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)));
        // The runtime answers from the rows, as in production.
        var rows = new ReviewRuntimeQueryAdapter(
                mock(RunStatistics.class),
                jobRows,
                runtimeRows,
                agentRuns,
                mock(RunModelUsage.class),
                mock(ReviewTimingFactsQuery.class));
        when(runtime.runtime(anyLong(), any()))
                .thenAnswer(call -> rows.runtime(call.getArgument(0), call.getArgument(1)));
        when(runtime.activeJobIds(anyLong(), any()))
                .thenAnswer(call -> rows.activeJobIds(call.getArgument(0), call.getArgument(1)));
        when(runtime.unsettledJobIds(anyLong(), any()))
                .thenAnswer(call -> rows.unsettledJobIds(call.getArgument(0), call.getArgument(1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB", "SLACK", "OUTLINE"})
    void shouldStopTheRunningReviewsOfADisconnectedToolAndKeepNoResultOfThem(IntegrationKind kind) {
        connect(kind);
        var early = running(workOf(kind));
        var late = running(workOf(kind));
        var other = running(workOfAnotherTool(kind));
        storeResult(early);
        assertThat(results(early)).isOne();

        ConnectionFixtures.disconnect(lifecycle, erasures, connection(), byAnAdmin(), anyStrategy());

        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection().getEraseAfter()).isNull();
        assertThat(state(early)).isEqualTo(tuple("RUNNING", true));
        assertThat(state(late)).isEqualTo(tuple("RUNNING", true));
        assertThatThrownBy(() -> storeResult(late)).isInstanceOf(ResponseStatusException.class);
        assertThat(results(early)).isZero();
        assertThat(results(late)).isZero();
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
        var refusal = catchThrowable(() -> storeResult(late));
        assertThat(results(late)).as("results stored after the access ended").isZero();
        assertThat(refusal).isInstanceOf(ResponseStatusException.class);
        assertGoesOn(other);
    }

    /** This end sets no date for an erasure, and it closes the workspace. A new installation can open it again. */
    @Test
    void shouldStoreNoResultOnceTheAppIsUninstalledAtGitHub() {
        connect(IntegrationKind.GITHUB);
        var late = running(workOf(IntegrationKind.GITHUB));
        var other = running(workOfAnotherTool(IntegrationKind.GITHUB));

        lifecycle.record(
                workspace,
                IntegrationKind.GITHUB,
                Objects.requireNonNull(connection().getProviderAccountId()),
                "PROVIDER_UNINSTALLED",
                UUID.randomUUID().toString(),
                "GitHub reported the installation was deleted");

        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection().getEraseAfter()).as("no erasure follows").isNull();
        assertThat(state(late)).isEqualTo(tuple("RUNNING", true));
        sql.sql("UPDATE workspace SET status='ACTIVE',closing_at=NULL WHERE id=:id")
                .param("id", workspace)
                .update();
        assertThatThrownBy(() -> storeResult(late)).isInstanceOf(ResponseStatusException.class);
        assertThat(results(late)).isZero();
        assertGoesOn(other);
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
            assertThat(state(review)).isEqualTo(tuple("RUNNING", true));
            events.publishEvent(ended);
            assertThat(state(review)).isEqualTo(tuple("RUNNING", true));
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
                        "REPLACED_BY_INSTALL", "SYSTEM", null, UUID.randomUUID().toString(), null));

        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertGoesOn(review);
    }

    private void assertGoesOn(ReviewAdmissionData.Pending review) {
        assertThat(state(review)).isEqualTo(tuple("RUNNING", false));
        storeResult(review);
        assertThat(results(review)).isOne();
    }

    private void connect(IntegrationKind kind) {
        String name = UUID.randomUUID().toString();
        switch (kind.name()) {
            case "GITHUB" -> WorkspaceTestFixtures.connectGitHubApp(connections, base.workspace(), randomId());
            case "GITLAB" ->
                WorkspaceTestFixtures.connectGitLab(connections, base.workspace(), "https://" + name + ".example.test");
            case "SLACK" -> active(new Connection(workspace, kind, new SlackConfig(name, name, null)));
            case "OUTLINE" ->
                active(new Connection(workspace, kind, new OutlineConfig("https://" + name + ".example.test", name)));
            default -> throw new IllegalArgumentException("No review reads work of " + kind);
        }
        if (IntegrationKind.GITHUB.equals(kind) || IntegrationKind.GITLAB.equals(kind)) {
            var url = connection().getConfig().sourceServer(kind).orElseThrow();
            var provider = providers
                    .findByTypeAndServerUrl(kind.scmProviderType(), url)
                    .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(kind.scmProviderType(), url)));
            var link = new Identity();
            link.setAccount(base.account());
            link.setProviderId(Objects.requireNonNull(provider.getId()));
            link.setProviderUserKey(Long.toString(randomId()));
            identities.saveAndFlush(link);
        }
    }

    private void active(Connection connection) {
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
    }

    private Connection connection() {
        return connections.findByWorkspaceId(workspace).getFirst();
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
                    case MESSAGING -> "chat.thread";
                    case DOCUMENTATION -> "docs.document";
                    default -> "scm.pull_request";
                });
    }

    private static ItemKind workOfAnotherTool(IntegrationKind kind) {
        return workOf(IntegrationKind.SLACK.equals(kind) ? IntegrationKind.GITHUB : IntegrationKind.SLACK);
    }

    private ReviewAdmissionData.Pending running(ItemKind kind) {
        var source = connection();
        var pending = admissions.pending(
                data.onOtherWork(base, kind, randomId(), kind.equals(workOf(source.getKind())) ? source.getId() : null),
                Instant.now(),
                Objects.requireNonNull(base.account().getId()));
        admissions.running(pending, 1);
        return pending;
    }

    /** Stores a result as the review's attempt does. */
    private void storeResult(ReviewAdmissionData.Pending pending) {
        store.admit(
                workspace,
                pending.review().getId(),
                pending.jobId(),
                1,
                List.of(admissions.candidate(pending, ResultOutcome.NOT_MET)));
    }

    private int results(ReviewAdmissionData.Pending pending) {
        return sql.sql("SELECT COUNT(*) FROM result WHERE review_id=:id")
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
