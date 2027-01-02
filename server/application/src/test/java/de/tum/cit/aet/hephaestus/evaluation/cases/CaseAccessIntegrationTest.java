package de.tum.cit.aet.hephaestus.evaluation.cases;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.evaluation.cases.CaseAccess.Access;
import de.tum.cit.aet.hephaestus.evaluation.cases.CaseAccess.Dependencies;
import de.tum.cit.aet.hephaestus.evaluation.cases.CaseAccess.SavedCase;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.WorkspaceFeedbackPurgeAdapter;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class CaseAccessIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return item.workspaceId();
    }

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private ProductItemQuery items;

    @Autowired
    private CaseRows cases;

    @Autowired
    private CaseAccess access;

    @Autowired
    private SavedCaseRetention retention;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ReviewRequestTransactions transactions;

    @Autowired
    private Clock clock;

    private ItemRef item;
    private long pullRequest;
    private long comment;
    private SavedCase savedCase;

    @BeforeEach
    void save() {
        var scenario = monitored.of(data.scenario());
        long account = Objects.requireNonNull(scenario.account().getId());
        long ws = scenario.workspace().getId();
        var scope = OrganizationJobs.workspace(ws);
        item = scope.call(
                () -> items.require(ws, Objects.requireNonNull(scenario.item().getId())));
        savedCase = scope.call(() -> {
            pullRequest = StoredWorkFixtures.mirrorId(fixtureRows, ws, item.itemId());
            comment =
                    Objects.requireNonNull(fixtureRows.queryForObject("""
            INSERT INTO github.comment(native_id,server_id,pull_request_id,body,html_url,created_at,author_id)
            SELECT pr.native_id,pr.server_id,pr.id,'A private comment',html_url||'#377',now(),author_id FROM github.pull_request pr
            JOIN item i ON i.workspace_id=? AND i.kind='github.pull_request' AND i.server_id=pr.server_id
                AND i.native_id=CAST(pr.native_id AS text) WHERE pr.id=? AND i.id=?
            RETURNING id
            """, Long.class, ws, pullRequest, item.itemId()));
            var pinned = items.pin(item, null);
            fixtureRows.update(
                    "UPDATE github.connected_repository SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                            + WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                    ws);
            var nativeId = Objects.requireNonNull(fixtureRows.queryForObject(
                    "SELECT native_id FROM github.pull_request pr WHERE pr.id=?", Long.class, pullRequest));
            var repository = Objects.requireNonNull(fixtureRows.queryForObject(
                    "SELECT repository_id FROM github.pull_request pr WHERE pr.id=?", Long.class, pullRequest));
            var dependencies = new Dependencies(
                    1L,
                    item.kind().value(),
                    CaseAccess.connection(pinned),
                    List.of(),
                    Set.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    Set.of(new DiscussionEntries.Entry(DiscussionEntries.Kind.ISSUE_COMMENT, nativeId)),
                    Set.of(repository),
                    List.of());
            var now = clock.instant();
            var saved = new SavedCase(
                    UUID.randomUUID(),
                    ws,
                    account,
                    item.itemId(),
                    pinned.version().value(),
                    now,
                    now.plusSeconds(600),
                    dependencies);
            transactions.run(() -> {
                owners.ofJob(account);
                cases.insert(saved, "A note");
            });
            return saved;
        });
        assertThat(scope.call(this::decision)).isEqualTo(Access.AVAILABLE);
    }

    @Test
    void shouldStartTheIndexOfSavedCasesAtTheCursor(
            @Autowired SavedCaseRepository store,
            @Autowired SqlStatementCounter statements,
            @Autowired QueryPlans plans) {
        var start = TimeUuidCursor.newestFirst(null);
        var page = OrganizationJobs.workspace(savedCase.workspace())
                .call(() -> transactions.write(() -> {
                    owners.ofJob(savedCase.account());
                    return statements.measure(() ->
                            store.findPage(savedCase.workspace(), savedCase.account(), start.at(), start.id(), 50));
                }));

        assertThat(page.value()).hasSize(1);
        assertThat(plans.indexScans(page.sql()))
                .anyMatch(scan -> scan.index().equals("idx_evaluation_case_list")
                        && scan.condition().contains("ROW(captured_at, id) < ROW("));
    }

    @Test
    void shouldKeepTheNoteOfAnAuthorAndRemoveTheCaseOnlyForWordsInItsSavedInput(@Autowired CaseText text) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE evaluation_case SET runtime_case=jsonb_build_object('text','Their words') WHERE id=?",
                        savedCase.id());
        var author = new PersonScope(savedCase.account(), List.of(), List.of());
        var request = new TextErasure.Request(UUID.randomUUID(), savedCase.workspace(), author);

        assertThat(text.replace(request, words -> words.equals("A note") ? "[erased]" : words))
                .isZero();
        var notes = new ArrayList<String>();
        text.collect(request, notes::add);
        assertThat(notes).contains("A note");
        assertThat(decision()).isEqualTo(Access.AVAILABLE);

        assertThat(text.replace(request, words -> words.replace("Their words", "[erased]")))
                .isOne();
        assertRemoved();
    }

    private void assertRemoved() {
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT id FROM evaluation_case WHERE workspace_id=? AND id=?",
                                UUID.class,
                                savedCase.workspace(),
                                savedCase.id()))
                .isEmpty();
    }

    @Test
    void shouldRequireTheOriginalConnectionOfACase(@Autowired ConnectionRepository connections) {
        var peer = new Connection(
                item.workspaceId(),
                IntegrationKind.GITHUB,
                new GitHubAppConfig(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), null));
        ConnectionFixtures.reachState(peer, ConnectionState.ACTIVE);
        connections.saveAndFlush(peer);
        long connection = Objects.requireNonNull(savedCase.dependencies().connection());
        assertThat(accessThrough(connection)).isEqualTo(Access.AVAILABLE);
        assertThat(accessThrough(peer.getId())).isEqualTo(Access.ENDED);
    }

    private Access accessThrough(long connection) {
        var dependencies = new Dependencies(
                1L,
                item.kind().value(),
                connection,
                List.of(),
                Set.of(),
                List.of(),
                List.of(),
                List.of(),
                Set.of(),
                savedCase.dependencies().sourceRepositories(),
                List.of());
        var saved = new SavedCase(
                savedCase.id(),
                savedCase.workspace(),
                savedCase.account(),
                item.itemId(),
                "a".repeat(40),
                savedCase.capturedAt(),
                savedCase.expiresAt(),
                dependencies);
        return transactions.read(() -> access.check(saved, false));
    }

    private Access decision() {
        return transactions.read(() -> access.check(savedCase, false));
    }

    @Test
    void shouldKeepACaseThroughACommentEditAndANewComment() {
        fixtureRows.update("UPDATE github.comment SET body=? WHERE id=?", "Edited words", comment);
        fixtureRows.update("""
            INSERT INTO github.comment(native_id,server_id,pull_request_id,body,html_url,created_at,author_id)
            SELECT pr.native_id+1,pr.server_id,pr.id,'New comment',html_url||'#378',now(),author_id FROM github.pull_request pr
            JOIN item i ON i.workspace_id=? AND i.kind='github.pull_request' AND i.server_id=pr.server_id
                AND i.native_id=CAST(pr.native_id AS text) WHERE pr.id=? AND i.id=?
            """, item.workspaceId(), pullRequest, item.itemId());
        assertThat(decision()).isEqualTo(Access.AVAILABLE);
    }

    @Test
    void shouldTreatACommentWithNoWordsLeftAsRemoved() {
        fixtureRows.update("UPDATE github.comment SET body=? WHERE id=?", "  ", comment);
        assertThat(decision()).isEqualTo(Access.DISCUSSION_CHANGED);
        ScheduledLocks.free(jdbc, SavedCaseRetention.class, "purge");
        retention.purge();
        assertRemoved();
    }

    @Test
    void shouldPauseWhileTheAdminHasNoConfirmedRepositoryAccess() {
        fixtureRows.update(
                "UPDATE github.connected_repository SET public_observation_at=NULL,repository_visibility_confirmed_at=NULL WHERE workspace_id=?",
                item.workspaceId());
        assertThat(decision()).isEqualTo(Access.PAUSED);
        ScheduledLocks.free(jdbc, SavedCaseRetention.class, "purge");
        retention.purge();
        fixtureRows.update(
                "UPDATE github.connected_repository SET public_observation_at=now(),repository_visibility_confirmed_at=now() WHERE workspace_id=?",
                item.workspaceId());
        assertThat(decision()).isEqualTo(Access.AVAILABLE);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT id FROM evaluation_case WHERE workspace_id=? AND id=?",
                                UUID.class,
                                item.workspaceId(),
                                savedCase.id()))
                .containsExactly(savedCase.id());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEndTheCaseWhenTheProviderRemovesAComment(boolean paused, @Autowired ConnectionProblemRecorder problems) {
        if (paused) {
            problems.report(
                    Objects.requireNonNull(savedCase.dependencies().connection()),
                    item.workspaceId(),
                    ConnectionProblemType.PROVIDER_SUSPENDED,
                    false);
            assertThat(decision()).isEqualTo(Access.PAUSED);
        }
        assertThat(fixtureRows.update("DELETE FROM github.comment WHERE id=?", comment))
                .isOne();
        assertThat(items.find(item.workspaceId(), item.itemId())).isPresent();
        assertThat(decision()).isEqualTo(Access.DISCUSSION_CHANGED);
        ScheduledLocks.free(jdbc, SavedCaseRetention.class, "purge");
        retention.purge();
        assertRemoved();
    }

    @Test
    void shouldEndTheCaseWhenTheRepositoryLeavesTheWorkspace() {
        assertThat(fixtureRows.update(
                        "DELETE FROM github.connected_repository WHERE workspace_id=?", item.workspaceId()))
                .isOne();
        assertThat(decision()).isEqualTo(Access.ENDED);
        ScheduledLocks.free(jdbc, SavedCaseRetention.class, "purge");
        retention.purge();
        assertRemoved();
    }

    @Test
    void shouldEraseAllCasesAtWorkspacePurge(@Autowired WorkspaceFeedbackPurgeAdapter purge) {
        transactions.run(() -> purge.deleteWorkspaceData(item.workspaceId()));
        assertRemoved();
    }
}
