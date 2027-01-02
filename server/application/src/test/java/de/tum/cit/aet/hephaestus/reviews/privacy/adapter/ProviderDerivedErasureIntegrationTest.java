package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlannedWords;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Each integration's erasure removes the practice checks derived from its own work, and the feedback on them, and
 * nothing of the other integrations (ADR 0024).
 */
class ProviderDerivedErasureIntegrationTest extends BaseIntegrationTest {
    private static final ItemKind DOCUMENT = new ItemKind("outline.document");
    private static final ItemKind PULL_REQUEST = new ItemKind("github.pull_request");
    private static final ItemKind THREAD = new ItemKind("slack.thread");

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private RestoredCollectionErasures collections;

    @Autowired
    private OutlineDocumentErasure erasure;

    @Autowired
    private List<ItemErasure> modules;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ConversationContextLocks context;

    @Autowired
    private ConnectionCheckErasure checks;

    private Scenario scenario;
    private Connection outline;
    private Connection slack;
    private Connection github;
    private Map<ItemKind, Derived> derived;

    private record Derived(UUID check, UUID feedback, PlannedWords plan) {}

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        // The practice reviews pull requests; a check can still name work of another kind, as erasure must see.
        scenario = data.scenario(PULL_REQUEST, DefinitionTestFixtures.definition());
        long ws = scenario.workspace().getId();
        outline = OutlineTestFixtures.connection(connections, scenario.workspace());
        slack = active(ConnectionFixtures.slack(ws, new SlackConfig("T99", "Notes", null)));
        github = active(new Connection(ws, IntegrationKind.GITHUB, new GitHubAppConfig(null, null)));
        derived = Map.of(
                PULL_REQUEST, derive(data.onOtherWork(scenario, PULL_REQUEST, aSource(), github.getId())),
                DOCUMENT, derive(data.onOtherWork(scenario, DOCUMENT, aSource(), outline.getId())),
                THREAD, derive(data.onOtherWork(scenario, THREAD, aSource(), slack.getId())));
        slack = ended(slack);
        github = ended(github);
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB, github.pull_request",
        "GITLAB, gitlab.merge_request",
        "OUTLINE, outline.document",
        "SLACK, slack.thread"
    })
    void shouldEraseOnlyTheRowsOfTheWorkThatTheEndedConnectionBrought(IntegrationKind ended, String erased) {
        if (ended.equals(IntegrationKind.GITLAB)) {
            var gitlab = active(new Connection(
                    scenario.workspace().getId(), ended, new GitLabConfig("https://git.example.test", 42L, null)));
            var target = derive(data.onOtherWork(scenario, new ItemKind(erased), aSource(), gitlab.getId()));
            disconnect(ended(gitlab));
            assertThat(exists("review_check", target.check())).isFalse();
            assertThat(exists("feedback", target.feedback())).isFalse();
        } else
            disconnect(
                    ended.equals(IntegrationKind.GITHUB)
                            ? github
                            : ended.equals(IntegrationKind.OUTLINE) ? outline : slack);

        derived.forEach((kind, rows) -> {
            boolean kept = ended.equals(IntegrationKind.GITLAB) || !kind.equals(new ItemKind(erased));
            assertThat(exists("review_check", rows.check()))
                    .as("check on %s", kind)
                    .isEqualTo(kept);
            assertThat(exists("feedback", rows.feedback()))
                    .as("feedback on %s", kind)
                    .isEqualTo(kept);
            assertThat(rows.plan().forgotten())
                    .as("words in the plan of %s", kind)
                    .isEqualTo(!kept);
        });
    }

    /** Connections takes the fence before it calls an owner; a caller without it erases nothing. */
    @Test
    void shouldEraseNothingWhenTheCallerHoldsNoContextFence() {
        var ref = new WorkspaceConnectionRef(
                IntegrationKind.OUTLINE, scenario.workspace().getId(), "team", 1L);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> checks.erase(ref)))
                .isInstanceOf(IllegalStateException.class);

        derived.values()
                .forEach(
                        rows -> assertThat(exists("review_check", rows.check())).isTrue());
    }

    /** How work ends while its connection stays, and whether the checks on it go. */
    enum End {
        DOCUMENT_DELETED_IN_OUTLINE("outline.document", false),
        COLLECTION_REMOVED("outline.document", true),
        CHANNEL_ERASED("slack.thread", true),
        THREAD_TOO_OLD("slack.thread", true);

        private final String kind;
        private final boolean erases;

        End(String kind, boolean erases) {
            this.kind = kind;
            this.erases = erases;
        }
    }

    /**
     * The checks and the feedback of the ended work only. A document that Outline deleted keeps them, because a later
     * sync can bring it back (ADR 0094).
     */
    @ParameterizedTest
    @EnumSource(End.class)
    void shouldEraseOnlyTheRowsOfTheEndedWorkUnlessItsToolDeletedIt(End end) {
        var connection = outline;
        var document = OutlineTestFixtures.document(documents, connection);
        var kind = new ItemKind(end.kind);
        Scenario endedWork = kind.equals(DOCUMENT) ? on(document) : data.onOtherWork(scenario, kind, aSource());
        Scenario keptWork = kind.equals(DOCUMENT)
                ? on(OutlineTestFixtures.document(documents, connection))
                : data.onOtherWork(scenario, kind, aSource());
        long item = Objects.requireNonNull(endedWork.item().getId());
        Derived ended = derive(endedWork);
        Derived kept = derive(keptWork);

        long ws = scenario.workspace().getId();
        switch (end) {
            case DOCUMENT_DELETED_IN_OUTLINE ->
                OrganizationJobs.workspace(ws)
                        .run(() -> transactions.executeWithoutResult(
                                status -> erasure.deletedInOutline(ws, document.getId())));
            case COLLECTION_REMOVED ->
                assertThat(OrganizationJobs.workspace(ws)
                                .call(() -> collections.eraseAgain(ws, connection.getId(), document.getCollectionId())))
                        .isTrue();
            case CHANNEL_ERASED -> eraseThreads(ws, List.of(item), ItemErasure.Reason.REMOVED_HERE);
            case THREAD_TOO_OLD -> eraseThreads(ws, List.of(item), ItemErasure.Reason.TOO_OLD);
        }

        assertThat(exists("review_check", ended.check())).isEqualTo(!end.erases);
        assertThat(exists("feedback", ended.feedback())).isEqualTo(!end.erases);
        assertThat(ended.plan().forgotten()).isEqualTo(end.erases);
        assertThat(kept.plan().forgotten()).isFalse();
        assertThat(exists("review_check", kept.check())).isTrue();
        assertThat(exists("feedback", kept.feedback())).isTrue();
        derived.values()
                .forEach(
                        rows -> assertThat(exists("review_check", rows.check())).isTrue());
    }

    /** Each tool numbers its own work, so a thread can have the item number of a removed document as its native id. */
    @Test
    void shouldKeepTheRowsOfAThreadWithTheNumberOfTheRemovedDocument() {
        var connection = outline;
        var document = OutlineTestFixtures.document(documents, connection);
        Derived ended = derive(on(document));
        Derived kept = derive(data.onOtherWork(scenario, THREAD, Objects.requireNonNull(document.getItemId())));

        long ws = scenario.workspace().getId();
        assertThat(OrganizationJobs.workspace(ws)
                        .call(() -> collections.eraseAgain(ws, connection.getId(), document.getCollectionId())))
                .isTrue();

        assertThat(exists("review_check", ended.check())).isFalse();
        assertThat(exists("feedback", ended.feedback())).isFalse();
        assertThat(exists("review_check", kept.check())).isTrue();
        assertThat(exists("feedback", kept.feedback())).isTrue();
    }

    private Scenario on(OutlineDocument document) {
        return data.onItem(scenario, Objects.requireNonNull(document.getItemId()));
    }

    private void eraseThreads(long ws, List<Long> items, ItemErasure.Reason reason) {
        for (int call = 0; call < 2; call++)
            OrganizationJobs.workspace(ws)
                    .run(() -> transactions.executeWithoutResult(
                            status -> modules.forEach(module -> module.erase(ws, THREAD, items, reason))));
    }

    @Test
    void shouldEraseTheResultsOfARemovedThreadOnlyInItsOwnWorkspace() {
        long source = aSource();
        var removed = data.onOtherWork(scenario, THREAD, source);
        var ended = derive(removed);
        var elsewhere = derive(data.onOtherWork(data.scenario(), THREAD, source));
        long ws = scenario.workspace().getId();
        long item = Objects.requireNonNull(removed.item().getId());
        assertThat(jdbc.sql("UPDATE item SET removed_at=now() WHERE workspace_id=:ws AND id=:id")
                        .param("ws", ws)
                        .param("id", item)
                        .update())
                .isOne();

        eraseThreads(ws, List.of(item), ItemErasure.Reason.REMOVED_HERE);

        assertThat(exists("review_check", ended.check())).isFalse();
        assertThat(exists("feedback", ended.feedback())).isFalse();
        assertThat(exists("review_check", elsewhere.check())).isTrue();
        assertThat(exists("feedback", elsewhere.feedback())).isTrue();
    }

    @Test
    void shouldKeepEveryThreadWhenTheSelectionIsEmpty() {
        eraseThreads(scenario.workspace().getId(), List.of(), ItemErasure.Reason.REMOVED_HERE);
        eraseThreads(scenario.workspace().getId(), List.of(), ItemErasure.Reason.TOO_OLD);

        var thread = Objects.requireNonNull(derived.get(THREAD));
        assertThat(exists("review_check", thread.check())).isTrue();
        assertThat(exists("feedback", thread.feedback())).isTrue();
    }

    /** Reviews takes the reviews and the checks, which come before the stored dependencies in the lock order. */
    @Test
    void shouldAskReviewsBeforeTheStoredDependencies() {
        assertThat(modules)
                .extracting(module -> AopUtils.getTargetClass(module).getSimpleName())
                .containsExactly("ItemCheckErasure", "DocumentLooksErasure", "SourceDependencyErasure");
    }

    /**
     * ADR 0184 rule 6: a quiet edit goes with its original, also when it rests on a check that stays. Alone it would
     * lose the original's withdrawal and show again (#6157).
     */
    @Test
    void shouldEraseTheEditsOfTheErasedFeedback() {
        var original = Objects.requireNonNull(derived.get(DOCUMENT)).feedback();
        var edit = Objects.requireNonNull(derived.get(THREAD));
        jdbc.sql("UPDATE feedback SET replaces_id=:of,composition=jsonb_build_object('editOf',CAST(:of AS text))"
                        + " WHERE id=:id")
                .param("of", original)
                .param("id", edit.feedback())
                .update();

        disconnect(outline);

        assertThat(exists("feedback", original)).isFalse();
        assertThat(exists("feedback", edit.feedback())).isFalse();
        assertThat(exists("review_check", edit.check())).isTrue();
    }

    /** Each erasure's production caller holds the workspace's context fence in its transaction. */
    private void underTheFence(long ws, Runnable erasure) {
        OrganizationJobs.workspace(ws)
                .run(() -> transactions.executeWithoutResult(status -> {
                    context.exclude(List.of(ws));
                    erasure.run();
                }));
    }

    private void disconnect(Connection connection) {
        long ws = scenario.workspace().getId();
        underTheFence(ws, () -> checks.erase(connection.toRef()));
    }

    private Connection active(Connection connection) {
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    private Connection ended(Connection connection) {
        // The first supplied item gave the stored connection its server.
        connection =
                connections.findById(Objects.requireNonNull(connection.getId())).orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        return connections.saveAndFlush(connection);
    }

    private static long aSource() {
        return ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE);
    }

    private Derived derive(Scenario on) {
        ReviewCheck check = data.check(on, CheckOutcome.NOT_MET, Instant.now());
        long ws = on.workspace().getId();
        UUID feedback = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                                + "created_at,delivered_at)"
                                + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK','DELIVERED','Review this.',:at,:at)")
                .param("id", feedback)
                .param("ws", ws)
                .param("review", check.getReviewId())
                .param("item", check.getItemId())
                .param("developer", on.account().getId())
                .param("at", Timestamp.from(Instant.now()))
                .update();
        jdbc.sql("INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)"
                        + " VALUES(:id,:ws,:feedback,:check,:developer,0)")
                .param("id", FeedbackIds.basis(feedback, check.getId(), null))
                .param("ws", ws)
                .param("feedback", feedback)
                .param("check", check.getId())
                .param("developer", on.account().getId())
                .update();
        return new Derived(check.getId(), feedback, PlannedWords.of(check.getId()));
    }

    private boolean exists(String table, UUID id) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single()
                > 0;
    }
}
