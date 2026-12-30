package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationErasureInterleavings;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLlmConfig;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarter;
import de.tum.cit.aet.hephaestus.mentor.feedback.ConversationFeedbackRows;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.retention.SlackRetentionPurger;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.retention.SlackRetentionSweeper;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.adapter.ConnectionResultErasure;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's erasure redacts the Hephaestus answers that may show feedback derived from the person's data in a
 * teammate's conversation: every answer of a turn that claimed the feedback, whatever its receipt says, and each answer
 * that read one of them (#5150). The feedback is the teammate's own, from a review whose evidence copied the erased
 * developer's data. The teammate's questions stay.
 */
class ClaimedFeedbackAnswerErasureIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final ConversationLlmConfig ADMITTED = LlmCatalogTestFixtures.admittedConversationConfig();
    private static final String WORDS = "Pin the base image by digest in the release workflow.";
    private static final AtomicLong SLACK_TS = new AtomicLong();
    private static final AtomicLong SOURCE = new AtomicLong(9_100L);

    /** Whether a session waits on a workspace's context fence: an advisory lock on the key, not granted. */
    private static final String FENCE_WAITER = """
            SELECT EXISTS (SELECT 1 FROM pg_locks l
                           WHERE l.locktype = 'advisory' AND NOT l.granted AND l.objsubid = 1
                             AND ((l.classid::bigint << 32) | l.objid::bigint) = hashtextextended(?, 0))
            """;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationTurnCompletion completion;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ConversationPersonDataCatalog conversationStores;

    @Autowired
    private PracticesPersonDataCatalog practicesStores;

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionResultErasure results;

    @Autowired
    private SlackRetentionPurger retention;

    @Autowired
    private SlackRetentionSweeper sweeper;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private ResultMarkService marks;

    @Autowired
    private ConversationContextLocks context;

    @Autowired
    private SlackChannelErasure channels;

    @Autowired
    private RestoredCollectionErasures collections;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private OutlineDocumentErasure erasure;

    @Autowired
    private List<ItemErasure> modules;

    private record ClaimedInAChannel(String channel, long thread, UUID result, ConversationTurn turn, UUID feedback) {}

    private Workspace workspace;
    private long teammate;
    private PersonIdentity erased;
    private long administrator;
    private Conversation main;
    private UUID copyingJob;
    private Result teammateResult;

    @BeforeEach
    void setUpTeammateConversation() {
        User developer = persistUser("claimed-answer-teammate");
        workspace = createWorkspace("claimed-answer", "Hephaestus", "claimed-answer-org", AccountType.ORG, developer);
        teammate = accountId(developer);
        administrator =
                Objects.requireNonNull(persistInstanceAdmin("Administrator").getId());
        main = conversations.findOrCreateMain(workspace.getId(), teammate);
        var provider = gitProviderRepository.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://claimed-answer.example"));
        userRepository.saveAndFlush(TestUserFactory.createUser(4242L, "erased-developer", provider));
        erased = new PersonIdentity(Objects.requireNonNull(provider.getId()), "4242", null);
        var work = modelFixtures.work(workspace, "claimed-answer-practice", "scm.pull_request", 9_001L);
        teammateResult = modelFixtures.result(work, teammate, "Teammate result");
        copyingJob = work.job().getId();
        // The review's evidence copied the erased developer's data; its folder is already gone.
        modelFixtures.copied(teammateResult, new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "4242", null));
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)"
                        + " VALUES (?,?,?,'ERASED',CAST(? AS jsonb))",
                UUID.randomUUID(),
                workspace.getId(),
                copyingJob,
                mapper.writeValueAsString(Map.of(
                        "identities",
                        List.of(new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "4242", null)),
                        "repositories",
                        List.of())));
    }

    /** The message that showed the feedback goes with the person, and so does a later answer whose basis read it. */
    @Test
    void shouldRedactALaterAnswerThatReadTheMessageWhichShowedTheFeedback() {
        ConversationTurn showing = attempt(ConversationTurn.Surface.APP);
        UUID feedback = claimedAbout(showing);
        end(
                showing,
                List.of(
                        ConversationLedgerFixtures.showFeedback(
                                ConversationLedgerFixtures.piId(),
                                "Here is what I saw.",
                                Map.of("call-1", feedback),
                                WORDS),
                        shown("call-1")));
        keepPostedReceipt(showing, feedback);
        ConversationTurn followUp = attempt(ConversationTurn.Surface.APP);
        paths.forTurn(workspace.getId(), followUp.getId(), ZoneOffset.UTC);
        end(followUp, List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "So: " + WORDS)));

        erase();

        assertThat(answers(showing)).hasSize(1).allSatisfy(this::assertRedacted);
        assertThat(answers(followUp))
                .as("its basis read the message")
                .hasSize(1)
                .allSatisfy(this::assertRedacted);
        assertNoEntryHoldsTheWordsAndTheQuestionsStay();
    }

    /**
     * How the source of the result behind the feedback leaves the workspace, and whether the result and the answers go
     * with it.
     */
    enum Withdrawal {
        CODE_HOST_DISCONNECT("scm.pull_request", true, true),
        OUTLINE_DISCONNECT("docs.document", true, true),
        SLACK_DISCONNECT("chat.thread", true, true),
        SLACK_CHANNEL_ERASURE("chat.thread", true, true),
        SLACK_RETENTION("chat.thread", true, false),
        OUTLINE_COLLECTION_REMOVAL("docs.document", true, true),
        OUTLINE_DELETION("docs.document", false, false),
        ITEM_TOO_OLD("docs.document", true, false);

        final String kind;
        final boolean takesResult;
        final boolean erases;

        Withdrawal(String kind, boolean takesResult, boolean erases) {
            this.kind = kind;
            this.takesResult = takesResult;
            this.erases = erases;
        }
    }

    /**
     * #5278: a source withdrawal deletes the result behind feedback that a conversation showed. The message that showed
     * it and a later answer whose basis read that message go with it. A retention keeps them: each has its own. A
     * document that Outline deleted keeps its result, and so its answers.
     */
    @ParameterizedTest
    @EnumSource(Withdrawal.class)
    void shouldRedactTheAnswersThatShowedFeedbackWhenItsSourceIsWithdrawn(Withdrawal withdrawal) {
        var sourceConnection = sourceConnection(withdrawal);
        long source = source(withdrawal, sourceConnection);
        var work = modelFixtures.work(
                workspace,
                "withdrawn-" + source,
                withdrawal.kind,
                source,
                ReviewAudience.PERSONAL,
                sourceConnection.getId());
        Result withdrawn = modelFixtures.result(work, teammate, "Withdrawn result");
        ConversationTurn showing = attempt(ConversationTurn.Surface.APP);
        UUID feedback = claimedAbout(showing, withdrawn);
        end(
                showing,
                List.of(
                        ConversationLedgerFixtures.showFeedback(
                                ConversationLedgerFixtures.piId(),
                                "Here is what I saw.",
                                Map.of("call-1", feedback),
                                WORDS),
                        shown("call-1")));
        keepPostedReceipt(showing, feedback);
        ConversationTurn followUp = attempt(ConversationTurn.Surface.APP);
        paths.forTurn(workspace.getId(), followUp.getId(), ZoneOffset.UTC);
        end(followUp, List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "So: " + WORDS)));

        withdraw(withdrawal, source, sourceConnection);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE id=?", Long.class, withdrawn.getId()))
                .isEqualTo(withdrawal.takesResult ? 0 : 1);
        if (withdrawal.erases) {
            assertThat(answers(showing)).hasSize(1).allSatisfy(this::assertRedacted);
            assertThat(answers(followUp)).hasSize(1).allSatisfy(this::assertRedacted);
            assertNoEntryHoldsTheWordsAndTheQuestionsStay();
        } else {
            assertThat(answers(showing)).hasSize(1).allSatisfy(this::assertKept);
            assertThat(answers(followUp)).hasSize(1).allSatisfy(this::assertKept);
        }
    }

    /**
     * #5449: Slack did not confirm what the answer showed, so the receipt left the copy unconfirmed. A source withdrawal
     * (a Slack disconnect, an SCM or Outline disconnect, a channel erasure) and a Slack retention no longer wait for a
     * receipt that already came. Each treats the copy as a posted one: a withdrawal redacts the answers of the turn that
     * claimed it, and a retention keeps them.
     */
    @ParameterizedTest
    @EnumSource(Withdrawal.class)
    void shouldWithdrawTheSourceOfFeedbackWhoseSlackReplySlackDidNotConfirm(Withdrawal withdrawal) {
        var sourceConnection = sourceConnection(withdrawal);
        long source = source(withdrawal, sourceConnection);
        var work = modelFixtures.work(
                workspace,
                "unconfirmed-" + source,
                withdrawal.kind,
                source,
                ReviewAudience.PERSONAL,
                sourceConnection.getId());
        Result withdrawn = modelFixtures.result(work, teammate, "Withdrawn result");
        ConversationTurn showing = attempt(ConversationTurn.Surface.SLACK);
        UUID feedback = claimedAbout(showing, withdrawn);
        end(
                showing,
                List.of(
                        ConversationLedgerFixtures.showFeedback(
                                ConversationLedgerFixtures.piId(),
                                "Here is what I saw.",
                                Map.of("call-1", feedback),
                                WORDS),
                        shown("call-1")));
        ConversationFeedbackRows.unconfirmed(jdbc, workspace.getId(), feedback);
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");

        withdraw(withdrawal, source, sourceConnection);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE id=?", Long.class, withdrawn.getId()))
                .isEqualTo(withdrawal.takesResult ? 0 : 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM feedback WHERE id=?", Long.class, feedback))
                .isEqualTo(withdrawal.takesResult ? 0 : 1);
        if (withdrawal.erases) {
            assertThat(answers(showing)).hasSize(1).allSatisfy(this::assertRedacted);
            assertNoEntryHoldsTheWordsAndTheQuestionsStay();
        } else {
            assertThat(answers(showing)).hasSize(1).allSatisfy(this::assertKept);
        }
    }

    private void withdraw(Withdrawal withdrawal, long source, Connection sourceConnection) {
        long ws = workspace.getId();
        switch (withdrawal) {
            case CODE_HOST_DISCONNECT, OUTLINE_DISCONNECT, SLACK_DISCONNECT ->
                underTheFence(ws, () -> results.erase(sourceConnection.toRef()));
            case SLACK_CHANNEL_ERASURE -> channels.erase(ws, "C-WITHDRAW", Instant.now());
            case SLACK_RETENTION -> retention.purgeWorkspaceBefore(ws, Instant.ofEpochSecond(1_700_000_001));
            case OUTLINE_COLLECTION_REMOVAL -> {
                var document = documents.findById(source).orElseThrow();
                assertThat(collections.eraseAgain(ws, document.getConnectionId(), document.getCollectionId()))
                        .isTrue();
            }
            case OUTLINE_DELETION -> transactions.executeWithoutResult(status -> erasure.deletedInOutline(ws, source));
            case ITEM_TOO_OLD ->
                transactions.executeWithoutResult(status -> modules.forEach(module ->
                        module.eraseDocuments(sourceConnection.toRef(), List.of(source), ItemErasure.Reason.TOO_OLD)));
        }
    }

    /** A real source row for each withdrawal that selects its work from the mirror. */
    private Connection sourceConnection(Withdrawal withdrawal) {
        if (withdrawal.kind.equals("docs.document")) return OutlineTestFixtures.connection(connections, workspace);
        else {
            var connection = withdrawal.kind.equals("chat.thread")
                    ? new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig("T99", "Notes", null))
                    : new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
            ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
            return connections.saveAndFlush(connection);
        }
    }

    private long source(Withdrawal withdrawal, Connection sourceConnection) {
        return switch (withdrawal) {
            case OUTLINE_COLLECTION_REMOVAL, OUTLINE_DELETION ->
                OutlineTestFixtures.document(documents, sourceConnection).getId();
            case SLACK_CHANNEL_ERASURE, SLACK_RETENTION -> {
                new SlackThreadTestSupport(jdbc, sourceConnection.getId())
                        .seedChannel(workspace.getId(), "T99", "C-WITHDRAW", "ACTIVE");
                yield Objects.requireNonNull(jdbc.queryForObject(
                        "INSERT INTO slack_thread(workspace_id,connection_id,slack_team_id,slack_channel_id,slack_thread_ts,last_ts)"
                                + " VALUES (?,?,'T99','C-WITHDRAW','1700000000.000001','1700000000.000001') RETURNING id",
                        Long.class,
                        workspace.getId(),
                        sourceConnection.getId()));
            }
            default -> SOURCE.incrementAndGet();
        };
    }

    /** The turn's answers after the call read the words too, although their basis predates the turn. */
    @Test
    void shouldRedactEveryAnswerOfTheTurnThatShowedTheFeedback() {
        ConversationTurn turn = attempt(ConversationTurn.Surface.APP);
        UUID feedback = claimedAbout(turn);
        end(
                turn,
                List.of(
                        ConversationLedgerFixtures.showFeedback(
                                ConversationLedgerFixtures.piId(),
                                "Here is what I saw.",
                                Map.of("call-1", feedback),
                                WORDS),
                        shown("call-1"),
                        ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "In short: " + WORDS)));
        keepPostedReceipt(turn, feedback);

        erase();

        assertThat(answers(turn)).hasSize(2).allSatisfy(this::assertRedacted);
        assertNoEntryHoldsTheWordsAndTheQuestionsStay();
    }

    /** Silent Mode kept the reply inside. At upgrade, a claim without a receipt still had to be treated as uncertain. */
    @Test
    void shouldRedactTheAnswersOfASlackTurnWhoseReplySilentModeKept() {
        ConversationTurn turn = attempt(ConversationTurn.Surface.SLACK);
        UUID feedback = claimedAbout(turn);
        end(
                turn,
                List.of(
                        ConversationLedgerFixtures.showFeedback(
                                ConversationLedgerFixtures.piId(),
                                "Here is what I saw.",
                                Map.of("call-1", feedback),
                                WORDS),
                        shown("call-1"),
                        ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "In short: " + WORDS)));
        completion.recordSilenced(workspace.getId(), turn.getId());
        ConversationFeedbackRows.unconfirmedAtUpgrade(jdbc, workspace.getId(), feedback);
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");

        erase(true);

        assertThat(answers(turn)).hasSize(2).allSatisfy(this::assertRedacted);
        assertNoEntryHoldsTheWordsAndTheQuestionsStay();
    }

    /**
     * The old runner used the trimmed id but stored the original call. Erasure still reaches the answer through the
     * turn on the unconfirmed receipt.
     */
    @Test
    void shouldRedactTheAnswersOfATurnWhoseCallNamedTheFeedbackWithPadding() {
        ConversationTurn turn = attempt(ConversationTurn.Surface.APP);
        UUID feedback = claimedAbout(turn);
        end(
                turn,
                List.of(
                        ConversationLedgerFixtures.toolCall(
                                ConversationLedgerFixtures.piId(),
                                "call-1",
                                "show_feedback",
                                mapper.createObjectNode()
                                        .put("feedbackId", " " + feedback + " ")
                                        .put("text", WORDS)),
                        shown("call-1"),
                        ConversationLedgerFixtures.answer(
                                ConversationLedgerFixtures.piId(), "That was the feedback.")));
        ConversationFeedbackRows.unconfirmedAtUpgrade(jdbc, workspace.getId(), feedback);
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");

        erase();

        assertThat(answers(turn)).hasSize(2).allSatisfy(this::assertRedacted);
        assertNoEntryHoldsTheWordsAndTheQuestionsStay();
    }

    /**
     * A receipt that binds its answer after the steps selected what to erase. The first step's selection names no
     * answer, so the {@code feedback_copy} step finds it through the claimed turn. No supported flow reaches this today:
     * an unsettled claim refuses the erasure (#5440).
     */
    @Test
    void shouldRedactTheAnswersOfAReceiptThatBindsAfterTheStepsSelected() {
        ConversationTurn turn = attempt(ConversationTurn.Surface.APP);
        UUID feedback = claimedAbout(turn);
        var scope =
                new PersonScope(null, List.of(erased), List.of(), List.of(), List.of(), List.of(), List.of(copyingJob));
        PersonDataContributor messages = step(conversationStores, "conversation_entry_feedback_copy");
        PersonDataContributor copies = step(practicesStores, "feedback_copy");
        var selectedMessages = messages.select(scope);
        var selectedCopies = copies.select(scope);
        assertThat(selectedCopies.rows()).hasSize(1);
        end(
                turn,
                List.of(
                        ConversationLedgerFixtures.showFeedback(
                                ConversationLedgerFixtures.piId(),
                                "Here is what I saw.",
                                Map.of("call-1", feedback),
                                WORDS),
                        shown("call-1"),
                        ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "In short: " + WORDS)));
        keepPostedReceipt(turn, feedback);

        transactions.executeWithoutResult(tx -> messages.erase(selectedMessages, scope));
        transactions.executeWithoutResult(tx -> copies.erase(selectedCopies, scope));

        assertThat(answers(turn)).hasSize(2).allSatisfy(this::assertRedacted);
        assertNoEntryHoldsTheWordsAndTheQuestionsStay();
    }

    private ClaimedInAChannel claimedInActiveChannel() {
        var claimed = claimedInAChannel();
        long ws = workspace.getId();
        var slack = new SlackThreadTestSupport(jdbc);
        slack.seedChannel(ws, "T1", claimed.channel(), "ACTIVE");
        slack.seedMessage(ws, "T1", claimed.channel(), "1700000000.000001", null, "Message");
        return claimed;
    }

    @Test
    void shouldRetryOnlyTheWorkspaceWhoseThreadCouldNotBeErased() {
        var claimed = claimedInActiveChannel();
        long other = createWorkspace("other", "Other", "other-org", AccountType.ORG, persistUser("other-owner"))
                .getId();
        var slack = new SlackThreadTestSupport(jdbc);
        String ts = "1700000000.000001";
        slack.seedChannel(other, "T2", "C-OTHER", "ACTIVE");
        slack.seedThread(other, "C-OTHER", ts, ts, 1, "{}");
        slack.seedMessage(other, "T2", "C-OTHER", ts, null, "Message");

        // Refuse the last delete, after the results, feedback and messages.
        try (var _ = new RefusingTrigger("slack_thread", "DELETE", "id", claimed.thread())) {
            assertThat(sweeper.sweepNow()).isOne();
            assertClaimedRows(claimed, true);
            assertThat(jdbc.queryForList("SELECT id FROM slack_thread WHERE workspace_id=?", Long.class, other))
                    .isEmpty();
            assertThat(jdbc.queryForList("SELECT id FROM slack_message WHERE workspace_id=?", Long.class, other))
                    .isEmpty();
        }

        assertThat(sweeper.sweepNow()).isOne();
        assertThreadRows(claimed, false);
        assertThat(answers(claimed.turn())).hasSize(1).allSatisfy(this::assertKept);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveNoMarkWhenAResultIsMarkedBesideChannelErasure(boolean eraserFirst) {
        var claimed = claimedInActiveChannel();
        long ws = workspace.getId();
        var erase = Tx.stopping(
                () -> {
                    channels.erase(ws, claimed.channel(), Instant.now());
                    return true;
                },
                "ORDER BY v.id FOR UPDATE");
        var mark = Tx.stopping(
                () -> {
                    try {
                        marks.create(
                                ws, claimed.result(), ResultMarkKind.INCORRECT, teammate, "The thread says otherwise.");
                        return true;
                    } catch (EntityNotFoundException gone) {
                        assertThat(gone).hasMessageContaining("result");
                        return false;
                    }
                },
                "insert into result_mark (");

        var outcome = eraserFirst
                ? meetings.meet(erase, Tx.running(mark.work()))
                : meetings.meet(mark, Tx.running(erase.work()));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(eraserFirst ? outcome.second() : outcome.first()).isEqualTo(!eraserFirst);
        assertClaimedRows(claimed, false);
        assertThat(jdbc.queryForList("SELECT id FROM result_mark WHERE result_id=?", UUID.class, claimed.result()))
                .isEmpty();
    }

    @Test
    void shouldKeepTheThreadAndItsFeedbackWhenTheAnswerCannotBeErased() {
        var claimed = claimedInActiveChannel();
        long ws = workspace.getId();
        var removal = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        removal.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transactions.executeWithoutResult(holder -> {
            jdbc.queryForList("SELECT id FROM conversation WHERE id = ? FOR UPDATE", main.getId());
            assertThatThrownBy(() -> removal.executeWithoutResult(status -> {
                        jdbc.execute("SET LOCAL lock_timeout = '300ms'");
                        channels.erase(ws, claimed.channel(), Instant.now());
                    }))
                    .isInstanceOf(PessimisticLockingFailureException.class);
        });

        assertClaimedRows(claimed, true);
        assertThat(answers(claimed.turn())).hasSize(1).allSatisfy(this::assertKept);
        channels.erase(ws, claimed.channel(), Instant.now());
        channels.erase(ws, claimed.channel(), Instant.now());
        assertClaimedRows(claimed, false);
        assertThat(answers(claimed.turn())).hasSize(1).allSatisfy(this::assertRedacted);
    }

    private void assertClaimedRows(ClaimedInAChannel claimed, boolean kept) {
        assertThat(jdbc.queryForObject(
                        "SELECT consent_state FROM slack_monitored_channel WHERE workspace_id=? AND slack_channel_id=?",
                        String.class,
                        workspace.getId(),
                        claimed.channel()))
                .isEqualTo(kept ? "ACTIVE" : "REVOKED");
        assertThreadRows(claimed, kept);
    }

    private void assertThreadRows(ClaimedInAChannel claimed, boolean kept) {
        assertThat(jdbc.queryForList(
                        "SELECT id FROM slack_message WHERE workspace_id=? AND slack_channel_id=?",
                        Long.class,
                        workspace.getId(),
                        claimed.channel()))
                .hasSize(kept ? 1 : 0);
        assertThat(jdbc.queryForList("SELECT id FROM slack_thread WHERE id=?", Long.class, claimed.thread()))
                .hasSize(kept ? 1 : 0);
        assertThat(jdbc.queryForList("SELECT id FROM result WHERE id=?", UUID.class, claimed.result()))
                .hasSize(kept ? 1 : 0);
        assertThat(jdbc.queryForList("SELECT id FROM feedback WHERE id=?", UUID.class, claimed.feedback()))
                .hasSize(kept ? 1 : 0);
    }

    /**
     * The {@code feedback_copy} step of a person's erasure and a Slack channel erasure, on the same
     * claimed feedback, in both orders ({@link ConversationErasureInterleavings}). The step redacts the claimed
     * answers, then deletes the copies. The channel erasure locks the feedback and its copies, then redacts the same
     * answers. Both hold the workspace's context fence first, so the side that comes second waits on the fence, not on
     * a row that the first side holds. Without the fence on the step, each side would wait on the other's rows, and in
     * those opposite orders the two could each hold what the other wanted.
     */
    @Test
    void shouldSerializeTheCopyStoreAndAChannelErasure() {
        long ws = workspace.getId();
        var scope =
                new PersonScope(null, List.of(erased), List.of(), List.of(), List.of(), List.of(), List.of(copyingJob));
        PersonDataContributor copies = step(practicesStores, "feedback_copy");
        var claimed = new AtomicReference<>(claimedInAChannel());
        var selected = new AtomicReference<>(copies.select(scope));
        var leader = new AtomicBoolean();

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                2,
                hold -> transactions.executeWithoutResult(status -> {
                    boolean first = leader.compareAndSet(false, true);
                    channels.erase(ws, claimed.get().channel(), Instant.now());
                    hold.run();
                    if (first) awaitAWaiterOnTheFence(ws);
                }),
                hold -> transactions.executeWithoutResult(status -> {
                    boolean first = leader.compareAndSet(false, true);
                    copies.erase(selected.get(), scope);
                    hold.run();
                    if (first) awaitAWaiterOnTheFence(ws);
                }),
                order -> {
                    var round = claimed.get();
                    assertThat(jdbc.queryForObject(
                                    "SELECT count(*) FROM feedback_copy WHERE feedback_id=?",
                                    Long.class,
                                    round.feedback()))
                            .as("copies of the erased feedback, %s", order)
                            .isZero();
                    assertThat(answers(round.turn())).hasSize(1).allSatisfy(this::assertRedacted);
                    leader.set(false);
                    claimed.set(claimedInAChannel());
                    selected.set(copies.select(scope));
                });
    }

    /** The first side of a pair, while it holds its locks: the second side waits on the fence, not on a row. */
    private void awaitAWaiterOnTheFence(long ws) {
        String key = "conversation-context:" + ws;
        Awaitility.await("the other side waits on the context fence")
                .atMost(Duration.ofSeconds(10))
                .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(FENCE_WAITER, Boolean.class, key)));
    }

    /**
     * Feedback that an ended turn claimed and showed, with the teammate's result from the copying review as its basis,
     * so the {@code feedback_copy} step selects its copy, and a result on a thread of a new Slack channel, so the
     * channel's erasure erases it.
     */
    private ClaimedInAChannel claimedInAChannel() {
        long source = SOURCE.incrementAndGet();
        String channel = "C-PAIR-" + source;
        long thread = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO slack_thread(workspace_id,slack_team_id,slack_channel_id,slack_thread_ts,last_ts)"
                        + " VALUES (?,'T1',?,'1700000000.000001','1700000000.000001') RETURNING id",
                Long.class,
                workspace.getId(),
                channel));
        var work = modelFixtures.work(workspace, "pair-" + source, "chat.thread", thread);
        Result onThread = modelFixtures.result(work, teammate, "Thread result");
        ConversationTurn showing = attempt(ConversationTurn.Surface.APP);
        UUID feedback = claimedAbout(showing);
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,1)",
                FeedbackIds.basis(feedback, onThread.getId(), null),
                workspace.getId(),
                feedback,
                onThread.getId(),
                teammate);
        end(
                showing,
                List.of(
                        ConversationLedgerFixtures.showFeedback(
                                ConversationLedgerFixtures.piId(),
                                "Here is what I saw.",
                                Map.of("call-1", feedback),
                                WORDS),
                        shown("call-1")));
        keepPostedReceipt(showing, feedback);
        return new ClaimedInAChannel(channel, thread, onThread.getId(), showing, feedback);
    }

    private void underTheFence(long ws, Runnable erasure) {
        transactions.executeWithoutResult(status -> {
            context.exclude(List.of(ws));
            erasure.run();
        });
    }

    private static PersonDataContributor step(PersonDataCatalog catalog, String store) {
        return catalog.contributors().stream()
                .filter(contributor -> contributor.store().equals(store))
                .findFirst()
                .orElseThrow();
    }

    /** A claimed and admitted attempt of a new question in the teammate's conversation. */
    private ConversationTurn attempt(ConversationTurn.Surface surface) {
        var asked = turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        surface,
                        "What did the review say?",
                        UUID.randomUUID().toString(),
                        surface == ConversationTurn.Surface.SLACK
                                ? "1700000000." + String.format("%06d", SLACK_TS.incrementAndGet())
                                : null,
                        null));
        ConversationTurn turn = claims.claim(asked.turn());
        transactions.executeWithoutResult(tx -> turns.admit(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                ConversationTurnStarter.admission(ADMITTED).toJson()));
        return turn;
    }

    /** Feedback for the teammate that the attempt claimed, with the teammate's result from the copying review as its basis. */
    private UUID claimedAbout(ConversationTurn turn) {
        return claimedAbout(turn, teammateResult);
    }

    private UUID claimedAbout(ConversationTurn turn, Result result) {
        UUID feedback = ConversationFeedbackRows.claimedBy(jdbc, workspace.getId(), teammate, turn.getId(), WORDS);
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                FeedbackIds.basis(feedback, result.getId(), null),
                workspace.getId(),
                feedback,
                result.getId(),
                teammate);
        return feedback;
    }

    private static JsonNode shown(String callId) {
        return ConversationLedgerFixtures.toolResult(
                ConversationLedgerFixtures.piId(), callId, "show_feedback", "Shown", false);
    }

    private void end(ConversationTurn turn, List<JsonNode> entries) {
        completion.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnCompletion.Ending(ConversationTurn.Status.DONE, entries, null, null, null));
    }

    private String settled(UUID feedback) {
        return ConversationFeedbackRows.settled(jdbc, feedback);
    }

    private void keepPostedReceipt(ConversationTurn turn, UUID feedback) {
        var entry = answers(turn).getFirst();
        ConversationFeedbackRows.delivered(jdbc, workspace.getId(), turn.getId(), entry, feedback);
        assertThat(settled(feedback)).isEqualTo("DELIVERED/POSTED/" + entry);
    }

    private void erase() {
        erase(false);
    }

    private void erase(boolean confirmedNoExternalCopy) {
        var preview = personData.preview(administrator, null, List.of(erased));
        assertThat(preview.request().getScopeJson()).contains(copyingJob.toString());
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, confirmedNoExternalCopy, false);
        personData.run(request);
        var receipt = personData.get(request).request();
        assertThat(receipt.getState())
                .as("erasure failure: %s", receipt.getFailureCode())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private List<UUID> answers(ConversationTurn turn) {
        return jdbc
                .queryForList(
                        "SELECT id FROM conversation_entry WHERE turn_id=? AND kind='ANSWER' ORDER BY seq",
                        UUID.class,
                        turn.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private void assertRedacted(UUID entry) {
        assertThat(jdbc.queryForObject(
                        "SELECT redacted_at IS NOT NULL AND text='' FROM conversation_entry WHERE id=?",
                        Boolean.class,
                        entry))
                .as("answer %s is redacted", entry)
                .isTrue();
    }

    private void assertKept(UUID entry) {
        assertThat(jdbc.queryForObject(
                        "SELECT redacted_at IS NULL FROM conversation_entry WHERE id=?", Boolean.class, entry))
                .as("answer %s keeps its words", entry)
                .isTrue();
    }

    private void assertNoEntryHoldsTheWordsAndTheQuestionsStay() {
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_entry WHERE conversation_id=?"
                                + " AND strpos(text || COALESCE(CAST(payload AS text),''), ?) > 0",
                        Long.class,
                        main.getId(),
                        WORDS))
                .isZero();
        assertThat(jdbc.queryForList(
                        "SELECT redacted_at IS NULL FROM conversation_entry WHERE conversation_id=? AND kind='USER'",
                        Boolean.class,
                        main.getId()))
                .isNotEmpty()
                .containsOnly(true);
    }
}
