package de.tum.cit.aet.hephaestus.accounts.auth.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackOutcomes;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfileRemovalAdapter;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.EmptyMentorHistory;
import de.tum.cit.aet.hephaestus.testconfig.HeapOrder;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.testconfig.SessionStores;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A ready export goes when something that it shows is erased, withdrawn or replaced, in the transaction of that change.
 * An export that does not show it stays. What a Mentor said has its own tests: SessionCopiesErasureIntegrationTest,
 * ErasurePendingAccountExportIntegrationTest and MentorOperationsTest.
 */
class AccountExportMessageErasureIntegrationTest extends BaseIntegrationTest implements EmptyMentorHistory {

    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final String ERASED = "Alex reviewed the API.";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ExportGenerationWorker worker;

    @Autowired
    private AccountExportRepository repository;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private FeedbackCopyRepository copies;

    @Autowired
    private FeedbackRepository feedbackRows;

    @Autowired
    private FeedbackOutcomes outcomes;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AccountExportWriter writer;

    @Autowired
    private List<PersonDataCatalog> personDataCatalogs;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private MentorProfileRemovalAdapter removals;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private SlackMessageRepository messages;

    @Autowired
    private SlackIngestService slack;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldExpireOnlyTheOwnersPublishedCopyWhenTheProfileIsErased() {
        var scenario = data.scenario();
        long owner = Objects.requireNonNull(scenario.account().getId());
        long unrelated =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ownerScope.ofJob(owner);
            jdbc.update(
                    "INSERT INTO feedback_preference(id,account_id,words) VALUES (?, ?, 'short replies')",
                    UUID.randomUUID(),
                    owner);
        });
        long published = readyExport(owner);
        long sibling = readyExport(unrelated);
        long pending = seedExport(owner);
        assertThat(payload(published, owner)).contains("short replies");

        removals.eraseAccount(owner);

        var expired = read(published, owner);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        assertThat(read(sibling, unrelated).getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(read(pending, owner).getStatus()).isEqualTo(AccountExport.Status.PENDING);
    }

    @Test
    void shouldExpireAnExportPublishedWhileProfileErasureWaitsForTheSources() throws Exception {
        long owner = Objects.requireNonNull(data.scenario().account().getId());
        long pending = seedExport(owner);
        var publication = HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, () -> {
            ownerScope.ofJob(owner);
            assertThat(writer.finish(pending, owner, () -> ERASED.getBytes(StandardCharsets.UTF_8), "FAILED"))
                    .isEqualTo(AccountExportWriter.Generation.READY);
        });
        var erasure = CompletableFuture.runAsync(() -> removals.eraseAccount(owner));
        publication.commitAfter(erasure, () -> assertThat(erasure).isNotDone());
        erasure.get(30, TimeUnit.SECONDS);
        var expired = read(pending, owner);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
    }

    /** Neither member has feedback, so only what their Mentor said there can end the export. */
    @Test
    void shouldExpireOnlyTheReadyExportsOfTheMembersOfADeletedWorkspace() {
        var deleted = data.scenario();
        long member = Objects.requireNonNull(deleted.account().getId());
        var kept = data.scenario();
        long other = Objects.requireNonNull(kept.account().getId());
        var sessions = new SessionStores(runtime, objectMapper);
        sessions.saidNothingOfASource(deleted.workspace().getId(), member);
        sessions.saidNothingOfASource(kept.workspace().getId(), other);
        long memberExport = readyExport(member);
        long otherExport = readyExport(other);
        assertThat(payload(memberExport, member)).contains(SessionStores.UNRELATED);

        lifecycle.purgeWorkspace(deleted.workspace().getWorkspaceSlug());

        var expired = read(memberExport, member);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        assertThat(read(otherExport, other).getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(payload(otherExport, other)).contains(SessionStores.UNRELATED);
    }

    /** Nobody knows who wrote the message, so no person leads to the answers that repeat it. Only the look does. */
    @Test
    void shouldExpireTheReadyExportWhenSlackDeletesAMessageWhoseAuthorIsUnknown() {
        String team = "T-UNKNOWN";
        String channelId = "C-UNKNOWN";
        String message = SlackTs.ofInstant(Instant.now().minusSeconds(30));
        var scenario = data.scenario();
        long workspace = scenario.workspace().getId();
        long reader = Objects.requireNonNull(scenario.account().getId());
        var connection = new Connection(workspace, IntegrationKind.SLACK, new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspace);
        channel.setSlackTeamId(team);
        channel.setConnectionId(Objects.requireNonNull(connection.getId()));
        channel.setSlackChannelId(channelId);
        channel.setConsentState(ConsentState.ACTIVE);
        channel.setConsentAnnouncedAt(Instant.now().minusSeconds(60));
        channel.setIngestAfter(Instant.now().minusSeconds(60));
        channels.saveAndFlush(channel);
        assertThat(messages.insertIfAbsent(
                        workspace, team, channelId, message, null, "U-UNKNOWN", null, SessionStores.REPEATED))
                .isEqualTo(1);
        var elsewhere = data.scenario();
        long other = Objects.requireNonNull(elsewhere.account().getId());
        var sessions = new SessionStores(runtime, objectMapper);
        sessions.saidNow(workspace, reader);
        sessions.saidNow(elsewhere.workspace().getId(), other);
        long readerExport = readyExport(reader);
        long otherExport = readyExport(other);
        assertThat(payload(readerExport, reader)).contains(SessionStores.REPEATED);

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        status -> slack.tombstoneMessage(team, channelId, message, EventSteps.untracked()));

        assertThat(jdbc.queryForObject(
                        "SELECT text IS NULL AND deleted_at IS NOT NULL FROM slack.message WHERE workspace_id = ?",
                        Boolean.class,
                        workspace))
                .isTrue();
        assertThat(sessions.of(workspace, reader)).containsExactly(SessionStores.UNRELATED);
        var expired = read(readerExport, reader);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        assertThat(sessions.of(elsewhere.workspace().getId(), other)).contains(SessionStores.REPEATED);
        assertThat(read(otherExport, other).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    @Test
    void shouldCommitSourceExpiryAndConcurrentPersonErasure() throws Exception {
        var scenario = data.scenario();
        long owner = Objects.requireNonNull(scenario.account().getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        UUID feedback = deliveredFeedback(result, owner, "DELIVERED", null, "Feedback that is erased.");
        var transactions = new TransactionTemplate(transactionManager);
        long first = Objects.requireNonNull(jdbc.queryForObject("SELECT nextval('account_export_id_seq')", Long.class));
        long second =
                Objects.requireNonNull(jdbc.queryForObject("SELECT nextval('account_export_id_seq')", Long.class));
        transactions.executeWithoutResult(ignored -> {
            ownerScope.ofJob(owner);
            jdbc.update(
                    ReadyExportFence.CTE
                            + "INSERT INTO account_export(id, account_id, status, expires_at, payload)"
                            + " SELECT id, ?, 'READY', now() + interval '1 day', '\\x01'"
                            + " FROM fence CROSS JOIN (VALUES (?::bigint), (?::bigint)) exports(id)",
                    owner,
                    owner,
                    first,
                    second);
        });
        // A heap scan visits the higher ID first.
        HeapOrder.store("account_export", List.of(second, first));

        var store = TestDataOwner.contributors(personDataCatalogs).stream()
                .filter(candidate -> candidate.store().equals("account_export"))
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(owner, List.of(), List.of());
        var selection = new PersonDataSelection(List.of(
                new PersonDataSelection.RowKey(Map.of("id", Long.toString(second))),
                new PersonDataSelection.RowKey(Map.of("id", Long.toString(first)))));
        var expiry = HeldTransaction.holdIn(transactions, jdbc, () -> {
            ownerScope.ofJob(owner);
            jdbc.update("DELETE FROM feedback WHERE id = ?", feedback);
            // Pause at the deferred sweep's first lock, before it can ask for the higher ID.
            jdbc.queryForObject("SELECT id FROM account_export WHERE id = ? FOR UPDATE", Long.class, first);
        });
        var erasure = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(ignored -> {
            ownerScope.ofJob(owner);
            jdbc.execute("SET LOCAL enable_indexscan = off");
            jdbc.execute("SET LOCAL enable_bitmapscan = off");
            assertThat(store.erase(selection, scope)).isEqualTo(2);
        }));
        expiry.commitAfter(erasure);
        erasure.get(20, TimeUnit.SECONDS);
        transactions.executeWithoutResult(ignored -> {
            ownerScope.ofJob(owner);
            assertThat(jdbc.queryForList("SELECT id FROM account_export WHERE id IN (?, ?)", Long.class, first, second))
                    .isEmpty();
        });
    }

    @Test
    void shouldExpireTheReadyExportOfTheDeveloperWhoseFeedbackAnErasureDeletes() {
        var scenario = data.scenario();
        long developer = Objects.requireNonNull(scenario.account().getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        UUID derived = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,"
                        + "delivered_at) VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK','DELIVERED',?,?,?)",
                derived,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getItemId(),
                result.getItemId(),
                result.getWorkspaceId(),
                developer,
                "Feedback derived from the erased person's review.",
                Timestamp.from(AT),
                Timestamp.from(AT));
        long unrelated =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        long developerExport = readyExport(developer);
        long unrelatedExport = readyExport(unrelated);
        assertThat(payload(developerExport, developer)).contains("Feedback derived from the erased person's review.");

        // As the erasure's feedback step does for feedback whose basis used the erased person's data.
        jdbc.update("DELETE FROM feedback WHERE id = ?", derived);

        AccountExport expired = read(developerExport, developer);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        assertThat(read(unrelatedExport, unrelated).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    @Test
    void shouldExpireTheReadyExportWhenAnErasureDeletesAPostedPieceBeforeItsFeedback() {
        var scenario = data.scenario();
        long developer = Objects.requireNonNull(scenario.account().getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        UUID feedback = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,"
                        + "delivered_at) VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK','DELIVERED','Kept feedback.',?,?)",
                feedback,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getItemId(),
                result.getItemId(),
                result.getWorkspaceId(),
                developer,
                Timestamp.from(AT),
                Timestamp.from(AT));
        UUID piece = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,path,body,state,created_at,posted_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'FILE_NOTE',0,'src/Example.java',?,'POSTED',CAST(? AS timestamptz),CAST(? AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,path,body,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,path,body,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,posted_at FROM sample JOIN stored USING(id)
                """,
                        piece,
                        result.getWorkspaceId(),
                        feedback,
                        "A note that quoted the erased person.",
                        Timestamp.from(AT),
                        Timestamp.from(AT));
        long exportId = readyExport(developer);
        assertThat(payload(exportId, developer)).contains("A note that quoted the erased person.");

        // The erasure deletes the posted copies in an earlier step than the feedback itself.
        jdbc.update("DELETE FROM feedback_copy WHERE id = ?", piece);

        AccountExport expired = read(exportId, developer);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
    }

    /** A withdrawn feedback shows its dates and not its text, also in an export built before the withdrawal. */
    @Test
    void shouldExpireTheReadyExportOfTheDeveloperWhoseFeedbackIsWithdrawn() {
        var scenario = data.scenario();
        long developer = Objects.requireNonNull(scenario.account().getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        UUID withdrawn = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,"
                        + "delivered_at) VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK','DELIVERED',?,?,?)",
                withdrawn,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getItemId(),
                result.getItemId(),
                result.getWorkspaceId(),
                developer,
                "Feedback that turned out to be wrong.",
                Timestamp.from(AT),
                Timestamp.from(AT));
        long unrelated =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        long developerExport = readyExport(developer);
        long unrelatedExport = readyExport(unrelated);
        assertThat(payload(developerExport, developer)).contains("Feedback that turned out to be wrong.");

        decide(result.getWorkspaceId(), withdrawn, "RESTORE");
        assertThat(read(developerExport, developer).getStatus())
                .as("a decision that hides nothing leaves the export")
                .isEqualTo(AccountExport.Status.READY);
        decide(result.getWorkspaceId(), withdrawn, "WITHDRAW");

        AccountExport expired = read(developerExport, developer);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        assertThat(read(unrelatedExport, unrelated).getStatus()).isEqualTo(AccountExport.Status.READY);
        long fresh = readyExport(developer);
        assertThat(payload(fresh, developer)).doesNotContain("Feedback that turned out to be wrong.");
    }

    /** A withdrawal also hides the delivered edits that replaced the withdrawn feedback (FeedbackVisibilitySql). */
    @Test
    void shouldExpireTheReadyExportThatShowsAnEditOfTheWithdrawnFeedback() {
        var scenario = data.scenario();
        long developer = Objects.requireNonNull(scenario.account().getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        UUID original = deliveredFeedback(result, developer, "REPLACED", null, "The first version of the feedback.");
        // Replaced before its delivery, so only the edit chain leads from the withdrawn feedback to a delivered one.
        jdbc.update("UPDATE feedback SET delivered_at = NULL WHERE id = ?", original);
        deliveredFeedback(result, developer, "DELIVERED", original, "The edited feedback that is withdrawn.");
        long exportId = readyExport(developer);
        assertThat(payload(exportId, developer))
                .as("the export shows only the edit")
                .contains("The edited feedback that is withdrawn.")
                .doesNotContain("The first version of the feedback.");

        decide(result.getWorkspaceId(), original, "WITHDRAW");

        AccountExport expired = read(exportId, developer);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        assertThat(payload(readyExport(developer), developer)).doesNotContain("The edited feedback that is withdrawn.");
    }

    /** A correction that retracts one posted finding takes it out of the export, also out of a ready one. */
    @Test
    void shouldExpireTheReadyExportWhenACorrectionRetractsAPostedFinding() {
        var scenario = data.scenario();
        long developer = Objects.requireNonNull(scenario.account().getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        long workspace = result.getWorkspaceId();
        UUID feedbackId = deliveredFeedback(result, developer, "DELIVERED", null, "Feedback with one posted finding.");
        UUID piece = postedFinding(workspace, feedbackId);
        long exportId = readyExport(developer);
        assertThat(payload(exportId, developer)).contains("A finding that turned out to be wrong.");

        correct(workspace, feedbackId, piece, "POSTED");
        assertThat(read(exportId, developer).getStatus())
                .as("a correction that keeps the finding leaves the export")
                .isEqualTo(AccountExport.Status.READY);
        correct(workspace, feedbackId, piece, "RETRACTED");

        AccountExport expired = read(exportId, developer);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        long next = readyExport(developer);
        assertThat(payload(next, developer)).doesNotContain("A finding that turned out to be wrong.");
        correct(workspace, feedbackId, piece, "RETRACTED");
        assertThat(read(next, developer).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    @Test
    void shouldKeepTheExportWhenOnlyTheRequestToRemoveACommentChanges() {
        var scenario = data.scenario();
        long developer = Objects.requireNonNull(scenario.account().getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        long workspace = result.getWorkspaceId();
        UUID feedbackId = deliveredFeedback(result, developer, "DELIVERED", null, "Feedback with one posted finding.");
        UUID piece = postedFinding(workspace, feedbackId);
        long exportId = readyExport(developer);
        assertThat(payload(exportId, developer)).contains("A finding that turned out to be wrong.");

        assertThat(jdbc.update(
                        "UPDATE feedback_copy SET removal_asked_at=now() WHERE workspace_id=? AND id=?",
                        workspace,
                        piece))
                .isOne();

        assertThat(read(exportId, developer).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    @Test
    void shouldKeepTheExportWhenTheFeedbackOfARetractedFindingWasNeverDelivered() {
        var scenario = data.scenario();
        long developer = Objects.requireNonNull(scenario.account().getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        long workspace = result.getWorkspaceId();
        UUID feedbackId = deliveredFeedback(result, developer, "READY", null, "Feedback that awaits delivery.");
        jdbc.update("UPDATE feedback SET delivered_at=NULL WHERE workspace_id=? AND id=?", workspace, feedbackId);
        UUID piece = postedFinding(workspace, feedbackId);
        long exportId = readyExport(developer);
        assertThat(payload(exportId, developer)).doesNotContain("A finding that turned out to be wrong.");

        correct(workspace, feedbackId, piece, "RETRACTED");

        assertThat(read(exportId, developer).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    private UUID postedFinding(long workspace, UUID feedbackId) {
        UUID piece = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,path,body,state,created_at,posted_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'FILE_NOTE',0,'src/Example.java',?,'POSTED',CAST(? AS timestamptz),CAST(? AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,path,body,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,path,body,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,posted_at FROM sample JOIN stored USING(id)
                """,
                        piece,
                        workspace,
                        feedbackId,
                        "A finding that turned out to be wrong.",
                        Timestamp.from(AT),
                        Timestamp.from(AT));
        return piece;
    }

    /** A quiet edit replaces the delivered original once the edit is posted, so its words leave the export. */
    @Test
    void shouldExpireTheReadyExportWhenAQuietEditReplacesTheDeliveredOriginal() {
        var scenario = data.scenario();
        long developer = Objects.requireNonNull(scenario.account().getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        long workspace = result.getWorkspaceId();
        UUID original = deliveredFeedback(result, developer, "DELIVERED", null, "The original words of the feedback.");
        long exportId = readyExport(developer);
        assertThat(payload(exportId, developer)).contains("The original words of the feedback.");
        deliveredFeedback(result, developer, "DELIVERED", original, "The quietly edited feedback.");

        moveOriginal(workspace, original, FeedbackState.DELIVERED);
        assertThat(read(exportId, developer).getStatus())
                .as("a delivery update that changes nothing the export shows leaves the export")
                .isEqualTo(AccountExport.Status.READY);
        // As FeedbackSendTransactions does when the edit's copies are posted.
        moveOriginal(workspace, original, FeedbackState.REPLACED);

        AccountExport expired = read(exportId, developer);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        assertThat(payload(readyExport(developer), developer))
                .contains("The quietly edited feedback.")
                .doesNotContain("The original words of the feedback.");
    }

    @Test
    void shouldWatchExactlyTheFeedbackStatesThatAnExportShows() {
        String definition = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT pg_get_triggerdef(oid) FROM pg_trigger WHERE tgrelid = 'public.feedback'::regclass"
                        + " AND tgname = 'trg_feedback_changed_exports'",
                String.class));
        assertThat(definition)
                .contains("old.person_account_id IS NOT NULL")
                .containsPattern("(?:public\\.)?account_export_feedback_state_visible\\(old\\.state\\)")
                .containsPattern("NOT (?:public\\.)?account_export_feedback_state_visible\\(new\\.state\\)");
        for (FeedbackState state : FeedbackState.values()) {
            assertThat(jdbc.queryForObject(
                            "SELECT public.account_export_feedback_state_visible(?)", Boolean.class, state.name()))
                    .as("export visibility of %s", state)
                    .isEqualTo(FeedbackState.VISIBLE_TO_DEVELOPER.contains(state));
        }
    }

    @ParameterizedTest
    @CsvSource({
        "DELIVERED, true,  FAILED,    false, READY",
        "DELIVERED, true,  FAILED,    true,  EXPIRED",
        "DELIVERED, true,  REPLACED,  false, EXPIRED",
        "REPLACED,  true,  DELIVERED, true,  READY",
        "READY,     false, DELIVERED, true,  READY"
    })
    void shouldExpireOnlyExportsThatShowTheChangedFeedback(
            FeedbackState before,
            boolean delivered,
            FeedbackState after,
            boolean bodyChanged,
            AccountExport.Status status) {
        var scenario = data.scenario();
        long developer = Objects.requireNonNull(scenario.account().getId());
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        String words = "Feedback before the update.";
        UUID id = deliveredFeedback(result, developer, before.name(), null, words);
        if (!delivered) {
            jdbc.update(
                    "UPDATE feedback SET delivered_at = NULL WHERE workspace_id = ? AND id = ?",
                    result.getWorkspaceId(),
                    id);
        }
        long exportId = readyExport(developer);

        jdbc.update(
                "UPDATE feedback SET state = ?, body = ?, delivered_at = ? WHERE workspace_id = ? AND id = ?",
                after.name(),
                bodyChanged ? "Feedback after the update." : words,
                Timestamp.from(AT),
                result.getWorkspaceId(),
                id);

        var export = read(exportId, developer);
        assertThat(export.getStatus()).isEqualTo(status);
        if (status == AccountExport.Status.EXPIRED)
            assertThat(export.getPayload()).isNull();
    }

    private void moveOriginal(long workspaceId, UUID feedbackId, FeedbackState state) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var row =
                    feedbackRows.findByIdAndWorkspaceId(feedbackId, workspaceId).orElseThrow();
            outcomes.update(row, state, null, row.getDeliveredAt());
        });
    }

    private UUID deliveredFeedback(Result result, long developer, String state, @Nullable UUID replaces, String body) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,"
                        + "delivered_at,replaces_id,composition) VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK',?,?,?,?,?,CAST(? AS jsonb))",
                id,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getItemId(),
                result.getItemId(),
                result.getWorkspaceId(),
                developer,
                state,
                body,
                Timestamp.from(AT),
                Timestamp.from(AT),
                replaces,
                replaces == null ? "{}" : "{\"editOf\": \"" + replaces + "\"}");
        return id;
    }

    private void correct(long workspaceId, UUID feedbackId, UUID copyId, String state) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> copies.confirmCorrection(workspaceId, feedbackId, copyId, state));
    }

    private void decide(long workspaceId, UUID feedbackId, String action) {
        jdbc.update(
                "INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,note,decided_at) VALUES (?,?,?,?,?,?)",
                UUID.randomUUID(),
                workspaceId,
                feedbackId,
                action,
                "Decided in the test",
                Timestamp.from(Instant.now()));
    }

    /** A worker of a release without the fence reads its sources unordered against an erasure: it may not publish. */
    @Test
    void shouldRefuseAPublicationThatDoesNotHoldTheOwnersExportFence() {
        var scenario = data.scenario();
        long owner = Objects.requireNonNull(scenario.account().getId());
        long exportId = seedExport(owner);

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    ownerScope.ofJob(owner);
                    jdbc.update(
                            "UPDATE account_export SET status = 'READY', payload = ?, completed_at = now(),"
                                    + " expires_at = now() + interval '2 days' WHERE id = ?",
                            "Words read before an erasure.".getBytes(StandardCharsets.UTF_8),
                            exportId);
                }))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("published only under its owner's export fence");
        assertThat(read(exportId, owner).getStatus()).isEqualTo(AccountExport.Status.PENDING);
    }

    private long readyExport(long accountId) {
        long exportId = seedExport(accountId);
        worker.generate(exportId, accountId);
        assertThat(read(exportId, accountId).getStatus()).isEqualTo(AccountExport.Status.READY);
        return exportId;
    }

    private long seedExport(long accountId) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(accountId);
            return repository.save(new AccountExport(accountId)).getId();
        }));
    }

    private AccountExport read(long exportId, long accountId) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(accountId);
            return repository.findById(exportId).orElseThrow();
        }));
    }

    private String payload(long exportId, long accountId) {
        return new String(Objects.requireNonNull(read(exportId, accountId).getPayload()), StandardCharsets.UTF_8);
    }
}
