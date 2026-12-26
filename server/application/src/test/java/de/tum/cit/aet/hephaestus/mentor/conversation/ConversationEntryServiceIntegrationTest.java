package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationExportAdapter;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

class ConversationEntryServiceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final Set<ConversationEntry.Surface> EVERY_SURFACE = ConversationTurn.Surface.APP.readable();

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private ConversationEntryService entries;

    @Autowired
    private ConversationSearch searches;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private ConversationRedaction redaction;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private SlackDataEraser slackContent;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private ConversationRetentionSweeper retention;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /** A fixture changes the schema as its owner: the application role cannot. */
    private final JdbcTemplate schemaOwner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private ConversationPersonDataCatalog personDataCatalog;

    @Autowired
    private ConversationExportAdapter accountExport;

    private Workspace workspace;
    private Conversation main;
    private long developerAccountId;

    @BeforeEach
    void setUpLedger() {
        User developer = persistUser("ask-entries-developer");
        workspace = createWorkspace("ask-entries", "Hephaestus", "ask-org", AccountType.ORG, developer);
        developerAccountId = accountId(developer);
        main = conversations.findOrCreateMain(workspace.getId(), developerAccountId);
    }

    private ConversationEntry stored(ConversationEntry entry) {
        return entryRepository.findById(entry.getId()).orElseThrow();
    }

    private JsonNode payload(ConversationEntry entry) {
        return Objects.requireNonNull(stored(entry).getPayload());
    }

    @Test
    void shouldRejectARequestIdWhenAnotherConversationAlreadyUsedIt() {
        ConversationEntry answer =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Answer"));
        Conversation thread = conversations.openThread(workspace.getId(), answer.getId());
        entries.appendOnce(workspace.getId(), main.getId(), ConversationLedgerFixtures.digest("wd-2"));

        assertThatThrownBy(() -> entries.appendOnce(
                        workspace.getId(), thread.getId(), ConversationLedgerFixtures.digest("wd-2")))
                .isInstanceOfSatisfying(
                        ConversationRejectedException.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(ConversationRejectedException.Reason.REQUEST_ID_REUSED));
    }

    @Test
    void shouldOrderThreadsBySlackRepliesWhenTheAppRepliedLastInTheOlderThread() {
        long workspaceId = workspace.getId();
        Conversation a = conversations.openThread(
                workspaceId, slackQuestion("First topic", "1.0").question().getId());
        Conversation b = conversations.openThread(
                workspaceId, slackQuestion("Second topic", "2.0").question().getId());
        Conversation appOnly = conversations.openThread(
                workspaceId, slackQuestion("Third topic", "3.0").question().getId());

        ask(appOnly, "Only an app reply");
        slackQuestion(a, "Older Slack reply", "4.0");
        slackQuestion(b, "Newer Slack reply", "5.0");
        ask(a, "Latest app reply");

        assertThat(entryRepository.findThreadSummariesOfMain(workspaceId, main.getId(), Set.of("SLACK"), false, 10))
                .extracting(ConversationEntryRepository.ThreadSummary::getConversationId)
                .containsExactly(b.getId(), a.getId());
        assertThat(entryRepository.findThreadSummariesOfMain(
                        workspaceId,
                        main.getId(),
                        EVERY_SURFACE.stream().map(Enum::name).toList(),
                        true,
                        10))
                .extracting(ConversationEntryRepository.ThreadSummary::getConversationId)
                .containsExactly(a.getId(), b.getId(), appOnly.getId());
    }

    @Test
    void shouldKeepNoCopyOfTheEarlierWordsWhenTheDeveloperEditsASlackMessageAfterItsTurnRan() {
        ConversationTurnService.Submission submission = slackQuestion("My token is tk-123", "1.5");
        ConversationTurn turn = claim(submission);
        ended(turn, ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "[Slack] My token is tk-123"));

        entries.editSlackMessage(workspace.getId(), main.getId(), "1.5", "My token is gone");

        ConversationEntry edited = stored(submission.question());
        assertThat(edited.getText()).isEqualTo("My token is gone");
        assertThat(payload(edited).toString()).doesNotContain("tk-123").contains("My token is gone");
    }

    @Test
    void shouldKeepNoCopyOfTheEarlierWordsWhenTheHostStoresAQuestionEditedSinceItsContextWasBuilt() {
        ConversationTurnService.Submission submission = slackQuestion("My token is tk-456", "1.6");
        ConversationTurn turn = claim(submission);
        entries.editSlackMessage(workspace.getId(), main.getId(), "1.6", "My token is gone");

        ended(turn, ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "[Slack] My token is tk-456"));

        assertThat(payload(submission.question()).toString())
                .doesNotContain("tk-456")
                .contains("My token is gone");
    }

    @Test
    void shouldEraseEveryCopyOfTheEarlierWordsButKeepTheMessageWhenTheDeveloperEditsASlackMessage() {
        ConversationTurnService.Submission asked = slackQuestion("Deploy on Friday", "2.1");
        ended(claim(asked), ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Fine"));
        ConversationEntry kept =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Kept"));
        ConversationEntry covering = entries.append(
                workspace.getId(), main.getId(), summary("Friday", ConversationLedgerFixtures.piIdOf(kept)));
        ConversationEntry quote = ended(runningTurn(main), searchResult(asked.question(), "Deploy on Friday"));

        entries.editSlackMessage(workspace.getId(), main.getId(), "2.1", "Deploy on Monday");

        assertThat(stored(covering).isRedacted()).isTrue();
        assertThat(stored(quote).isRedacted()).isTrue();
        assertThat(payload(quote).toString()).doesNotContain("Friday");
        ConversationEntry edited = stored(asked.question());
        assertThat(edited.isRedacted()).isFalse();
        assertThat(edited.getText()).isEqualTo("Deploy on Monday");
        assertThat(stored(kept).isRedacted()).isFalse();
    }

    @Test
    void shouldEraseWhatARunningTurnCopiedOfASlackMessageWhenTheDeveloperEditsItMeanwhile() {
        ConversationTurnService.Submission asked = slackQuestion("Deploy on Friday", "2.2");
        ended(claim(asked), ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Fine"));
        ConversationEntry kept =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Kept"));
        ConversationTurn running = runningTurn(main);

        entries.editSlackMessage(workspace.getId(), main.getId(), "2.2", "Deploy on Monday");
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(compaction("Friday", kept), searchResult(asked.question(), "Deploy on Friday")),
                        null,
                        null));

        assertThat(ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), running.getId()))
                .filteredOn(entry -> entry.getKind() != ConversationEntry.Kind.USER)
                .hasSize(2)
                .allSatisfy(copy -> assertThat(copy.isRedacted()).isTrue());
        assertThat(stored(asked.question()).getText()).isEqualTo("Deploy on Monday");
    }

    /**
     * A turn's end waits for the copy fence before it takes the asker's write fence. An erasure admission holds the copy
     * fence and then waits for the person's key, so an end that held the key while it waited for the fence would
     * deadlock with it (#6803). Here the fence is held, and the waiting end must leave the asker's account row free.
     */
    @Test
    void shouldHoldNoFenceOfTheAskerWhileATurnEndWaitsForTheCopyFence() throws Exception {
        ConversationTurn running = runningTurn(main);
        var holding = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var template = new TransactionTemplate(transactionManager);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<?> holder = executor.submit(() -> template.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(2165, 1)", Integer.class);
                holding.countDown();
                awaitRelease(release);
            }));
            try {
                assertThat(holding.await(30, TimeUnit.SECONDS)).isTrue();
                Future<?> end = executor.submit(() -> turns.end(
                        running.getWorkspaceId(),
                        running.getId(),
                        running.getAttempt(),
                        Objects.requireNonNull(running.getRunId()),
                        new ConversationTurnService.Ending(
                                ConversationTurn.Status.DONE,
                                List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Fine")),
                                null,
                                null)));
                Awaitility.await()
                        .atMost(10, TimeUnit.SECONDS)
                        .until(() -> Integer.valueOf(1)
                                .equals(schemaOwner.queryForObject(
                                        "SELECT count(*)::int FROM pg_locks WHERE locktype = 'advisory'"
                                                + " AND classid = 2165 AND objid = 1 AND NOT granted",
                                        Integer.class)));
                assertThat(end).isNotDone();
                assertThat(schemaOwner.queryForObject(
                                "SELECT 1 FROM account WHERE id = ? FOR UPDATE NOWAIT",
                                Integer.class,
                                developerAccountId))
                        .as("the waiting end holds no lock on the asker's account row")
                        .isEqualTo(1);
                release.countDown();
                holder.get(30, TimeUnit.SECONDS);
                end.get(30, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void shouldEraseTheReasoningOfARunningTurnWhenTheDeveloperEditsAMessageOfItsPathMeanwhile() {
        ConversationTurnService.Submission asked = slackQuestion("Deploy on Friday", "2.3");
        ConversationTurn running = claim(asked);
        ObjectNode answer = ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Fine");
        ((ArrayNode) answer.path("message").path("content"))
                .insert(
                        0,
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("type", "thinking")
                                .put("thinking", "Friday works."));

        entries.editSlackMessage(workspace.getId(), main.getId(), "2.3", "Deploy on Monday");
        ConversationEntry stored = ended(running, answer);

        assertThat(payload(stored).toString()).doesNotContain("Friday").doesNotContain("\"thinking\"");
        assertThat(stored.isRedacted()).isFalse();
        assertThat(stored.getText()).isEqualTo("Fine");
    }

    @Test
    void shouldKeepTheReasoningOfATurnWhenNoMessageOfItsPathWasEdited() {
        ConversationTurnService.Submission asked = slackQuestion("Deploy on Friday", "2.4");
        ObjectNode answer = ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Fine");
        ((ArrayNode) answer.path("message").path("content"))
                .insert(
                        0,
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("type", "thinking")
                                .put("thinking", "Friday works."));

        ConversationEntry stored = ended(claim(asked), answer);

        assertThat(payload(stored).toString()).contains("Friday works.");
    }

    @Test
    void shouldEraseSearchResultsThatQuoteAMessageWhenTheMessageIsErased() {
        ConversationEntry secret =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Rebase secret"));
        Conversation thread = conversations.openThread(workspace.getId(), secret.getId());
        ConversationTurn turn = runningTurn(thread);
        ConversationEntry result = ended(turn, searchResult(secret, "Rebase secret"));

        redaction.redact(List.of(secret.getId()));

        assertThat(stored(result).isRedacted()).isTrue();
        assertThat(payload(result).toString()).doesNotContain("Rebase secret").contains(ConversationRedaction.ERASED);
        assertThat(payload(result).path("message").path("toolCallId").asString())
                .isEqualTo("search-1");
    }

    @Test
    void shouldEraseEverySummaryAndSearchResultOfAMessageWhenTheDeveloperDeletesIt() {
        ConversationTurnService.Submission asked = ask(main, "Rebase secret");
        ConversationTurn answering = claim(asked);
        // The host reads the turn's context, which binds the question to the attempt's basis.
        paths.forTurn(workspace.getId(), answering.getId(), ZoneOffset.UTC);
        ConversationEntry answer = ended(
                answering,
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Noted the Rebase secret"));
        ConversationEntry covering = entries.append(
                workspace.getId(),
                main.getId(),
                summary("Asked about the rebase secret", ConversationLedgerFixtures.piIdOf(answer)));
        Conversation thread = conversations.openThread(workspace.getId(), answer.getId());
        ConversationEntry result = ended(runningTurn(thread), searchResult(asked.question(), "Rebase secret"));

        entries.deleteMessage(workspace.getId(), asked.question().getId());

        assertThat(stored(covering)).satisfies(summary -> {
            assertThat(summary.isRedacted()).isTrue();
            assertThat(summary.getText()).isEmpty();
            assertThat(summary.getPayload()).isNull();
        });
        assertThat(stored(result).isRedacted()).isTrue();
        assertThat(payload(result).toString()).doesNotContain("Rebase secret");
        // The answer derives from the question that its attempt read.
        assertThat(stored(answer).isRedacted()).isTrue();
        assertThat(stored(answer).getText()).isEmpty();
    }

    /** A message whose retention ends takes its summary and the search result that quotes it, as a delete does. */
    @Test
    void shouldEraseEverySummaryAndSearchResultOfAMessageWhenItsRetentionEnds() {
        ConversationTurnService.Submission asked = ask(main, "Rebase secret");
        ConversationEntry answer = ended(
                claim(asked),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Noted the Rebase secret"));
        ConversationEntry covering = entries.append(
                workspace.getId(),
                main.getId(),
                summary("Asked about the rebase secret", ConversationLedgerFixtures.piIdOf(answer)));
        Conversation thread = conversations.openThread(workspace.getId(), answer.getId());
        ConversationEntry result = ended(runningTurn(thread), searchResult(asked.question(), "Rebase secret"));
        // Far past any retention: the question alone is due, and its copies are newer.
        jdbcTemplate.update(
                "UPDATE conversation_entry SET created_at = now() - interval '2000 days' WHERE id = ?",
                asked.question().getId());

        retention.sweepNow();

        assertThat(stored(asked.question()).isRedacted()).isTrue();
        assertThat(stored(covering)).satisfies(summary -> {
            assertThat(summary.isRedacted()).isTrue();
            assertThat(summary.getText()).isEmpty();
        });
        assertThat(stored(result).isRedacted()).isTrue();
        assertThat(payload(result).toString()).doesNotContain("Rebase secret");
    }

    @Test
    void shouldRefuseToStoreASearchResultWhenTheDeveloperDeletedTheQuotedMessageFirst() {
        ConversationTurnService.Submission asked = ask(main, "Rebase secret");
        ended(claim(asked), ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Noted"));
        ConversationTurn reading = runningTurn(main);

        entries.deleteMessage(workspace.getId(), asked.question().getId());
        assertThatThrownBy(() -> ended(reading, searchResult(asked.question(), "Rebase secret")))
                .isInstanceOf(ConversationLeaseLostException.class);
    }

    @Test
    void shouldEraseANewSearchResultWhenItQuotesAMessageErasedSinceTheSearch() {
        ConversationEntry secret =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Rebase secret"));
        ConversationTurn turn = runningTurn(main);
        redaction.redact(List.of(secret.getId()));

        ConversationEntry result = ended(turn, searchResult(secret, "Rebase secret"));

        assertThat(stored(result).isRedacted()).isTrue();
        assertThat(payload(result).toString()).doesNotContain("Rebase secret");
    }

    @Test
    void shouldRedactTheEntryAndEverySummaryThatCoversItWhenAMessageIsErased() {
        ConversationEntry early =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Early secret"));
        ConversationEntry kept =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Kept"));
        ConversationEntry covering =
                entries.append(workspace.getId(), main.getId(), summary("S1", ConversationLedgerFixtures.piIdOf(kept)));
        ConversationEntry thread =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Parent"));
        Conversation side = conversations.openThread(workspace.getId(), thread.getId());
        ConversationEntry sideReply =
                entries.append(workspace.getId(), side.getId(), ConversationLedgerFixtures.hephaestus("Side"));
        ConversationEntry sideSummary = entries.append(
                workspace.getId(), side.getId(), summary("S2", ConversationLedgerFixtures.piIdOf(sideReply)));
        assertThat(payload(covering).path("fromSeq").asLong()).isEqualTo(early.getSeq());
        assertThat(payload(covering).path("toSeq").asLong()).isEqualTo(early.getSeq());

        redaction.redact(List.of(early.getId()));

        assertThat(stored(early).isRedacted()).isTrue();
        assertThat(stored(early).getText()).isEmpty();
        assertThat(payload(early).toString()).doesNotContain("Early secret").contains(ConversationRedaction.ERASED);
        assertThat(stored(covering).isRedacted()).isTrue();
        assertThat(stored(covering).getPayload()).isNull();
        // A thread's summary may have read the main conversation, so it goes too.
        assertThat(stored(sideSummary).isRedacted()).isTrue();
        assertThat(stored(kept).isRedacted()).isFalse();
        assertThat(stored(sideReply).isRedacted()).isFalse();
    }

    @Test
    void shouldEraseANewSummaryWhenItCoversAMessageErasedDuringItsAttempt() {
        ConversationEntry early =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Early secret"));
        ConversationEntry kept =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Kept"));
        ConversationTurn turn = runningTurn(main);
        redaction.redact(List.of(early.getId()));

        ConversationEntry written = ended(turn, compaction("Early secret", kept));

        assertThat(stored(written).getKind()).isEqualTo(ConversationEntry.Kind.SUMMARY);
        assertThat(stored(written).isRedacted()).isTrue();
        assertThat(stored(written).getText()).isEmpty();
    }

    @Test
    void shouldKeepANewSummaryWhenTheMessagesItCoversWereErasedBeforeItsAttempt() {
        ConversationEntry early =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Early secret"));
        ConversationEntry kept =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Kept"));
        redaction.redact(List.of(early.getId()));
        ConversationTurn turn = runningTurn(main);

        ConversationEntry written = ended(turn, compaction("Nothing secret", kept));

        assertThat(stored(written).isRedacted()).isFalse();
        assertThat(stored(written).getText()).isEqualTo("Nothing secret");
    }

    /**
     * A named summary that an earlier batch of the same erasure already erased as a copy still has its own copies
     * erased, as one statement would: here the summary that covers it (#5784).
     */
    @Test
    void shouldEraseTheSummaryOfASummaryThatAnEarlierBatchErased() {
        ConversationEntry answer =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Secret"));
        long seq = stored(answer).getSeq();
        UUID summary = summary(main, seq + 1, seq);
        UUID summaryOfSummary = summary(main, seq + 2, seq + 1);
        List<UUID> fillers = fillers(ConversationRedaction.REDACTION_BATCH - 1);
        // The answer and the fillers fill the first batch, which erases the summary as the answer's copy. The summary
        // is named in the second batch.
        var named = new ArrayList<UUID>();
        named.add(answer.getId());
        named.addAll(fillers);
        named.add(summary);

        redaction.redact(named);

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT redacted_at IS NOT NULL FROM conversation_entry WHERE id = ?",
                        Boolean.class,
                        summaryOfSummary))
                .isTrue();
    }

    /**
     * An answer whose basis read a summary that only the second batch reaches is erased with it, as one statement
     * would erase it (#5784).
     */
    @Test
    void shouldEraseAnAnswerThatReadASummaryOnlyALaterBatchReaches() {
        ConversationEntry answer =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Secret"));
        long seq = stored(answer).getSeq();
        UUID summary = summary(main, seq + 1, seq);
        UUID summaryOfSummary = summary(main, seq + 2, seq + 1);
        // A later answer whose basis read the summary of the summary.
        ConversationEntry reader =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Derived"));
        UUID basis = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO basis_edge (basis_id, source_id, source_kind, source_revision, workspace_id)"
                        + " VALUES (?, ?, 'ENTRY', 0, ?)",
                basis,
                summaryOfSummary,
                workspace.getId());
        jdbcTemplate.update("UPDATE conversation_entry SET basis_id = ? WHERE id = ?", basis, reader.getId());
        var named = new ArrayList<UUID>();
        named.add(answer.getId());
        named.addAll(fillers(ConversationRedaction.REDACTION_BATCH - 1));
        named.add(summary);

        redaction.redactWithDerived(named);

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT redacted_at IS NOT NULL FROM conversation_entry WHERE id = ?",
                        Boolean.class,
                        reader.getId()))
                .isTrue();
    }

    /**
     * A tool result that can copy anyone's data takes with it the answers that still hold words after it in its
     * conversation and its threads, and the answers of its own turn. It takes no answer before it, no answer that
     * another tool result outside the erasure copied, no question, and nothing in another workspace.
     */
    @Test
    void shouldEraseExactlyTheAnswersThatACopyingToolResultReaches() {
        ConversationTurn turn = claim(ask(main, "Read the notes"));
        long seq = entryRepository.findMaxSeqByWorkspaceIdAndConversationId(workspace.getId(), main.getId());
        UUID before = entry(main, seq + 1, "ANSWER", null, 30, false, null);
        UUID ownTurnBefore = entry(main, seq + 2, "ANSWER", null, 30, false, turn.getId());
        UUID copying = entry(main, seq + 3, "TOOL_RESULT", "fetch_context", 20, false, turn.getId());
        UUID after = entry(main, seq + 4, "ANSWER", null, 10, false, null);
        UUID digestAfter = entry(main, seq + 5, "DIGEST", null, 10, false, null);
        UUID redactedAfter = entry(main, seq + 6, "ANSWER", null, 10, true, null);
        UUID questionAfter = entry(main, seq + 7, "USER", null, 10, false, null);
        Conversation thread = conversations.openThread(workspace.getId(), before);
        UUID threadBefore = entry(thread, 1, "ANSWER", null, 30, false, null);
        UUID threadAfter = entry(thread, 2, "ANSWER", null, 10, false, null);
        Conversation colleague =
                conversations.findOrCreateMain(workspace.getId(), accountId(persistUser("ask-entries-copy-colleague")));
        UUID otherCopying = entry(colleague, 1, "TOOL_RESULT", "fetch_context", 20, false, null);
        UUID otherAfter = entry(colleague, 2, "ANSWER", null, 10, false, null);
        Conversation searched =
                conversations.findOrCreateMain(workspace.getId(), accountId(persistUser("ask-entries-copy-searched")));
        UUID searching = entry(searched, 1, "TOOL_RESULT", "search_conversation", 20, false, null);
        UUID searchedAfter = entry(searched, 2, "ANSWER", null, 10, false, null);
        User stranger = persistUser("ask-entries-copy-stranger");
        Workspace elsewhere =
                createWorkspace("ask-entries-else", "Hephaestus", "ask-else-org", AccountType.ORG, stranger);
        Conversation elsewhereMain = conversations.findOrCreateMain(elsewhere.getId(), accountId(stranger));
        UUID elsewhereAfter = entry(elsewhereMain, 1, "ANSWER", null, 10, false, null);
        List<UUID> all = List.of(
                before,
                ownTurnBefore,
                copying,
                after,
                digestAfter,
                redactedAfter,
                questionAfter,
                threadBefore,
                threadAfter,
                otherCopying,
                otherAfter,
                searching,
                searchedAfter,
                elsewhereAfter);
        Timestamp redactedBefore = redactedAt(redactedAfter);

        redaction.redactWithDerived(List.of(copying, searching));

        assertThat(all.stream().filter(id -> redactedAt(id) != null))
                .containsExactlyInAnyOrder(
                        ownTurnBefore, copying, after, digestAfter, redactedAfter, threadAfter, searching);
        assertThat(redactedAt(redactedAfter)).isEqualTo(redactedBefore);
    }

    /** An entry written as the ledger stores it, {@code minutesAgo} before now, redacted then if {@code redacted}. */
    private UUID entry(
            Conversation conversation,
            long seq,
            String kind,
            @Nullable String toolName,
            int minutesAgo,
            boolean redacted,
            @Nullable UUID turnId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                                payload, created_at, redacted_at, turn_id)
                SELECT ?, ?, ?, ?, ?, ?, 'APP', CASE WHEN ? THEN '' ELSE 'secret' END,
                       CASE WHEN CAST(? AS text) IS NULL THEN NULL ELSE jsonb_build_object('type', 'message', 'id',
                           'pi-' || ?, 'message', jsonb_build_object('role', 'toolResult', 'toolName', CAST(? AS text),
                               'toolCallId', 'c' || ?, 'content',
                               jsonb_build_array(jsonb_build_object('type', 'text', 'text', 'secret')))) END,
                       created, CASE WHEN ? THEN created END, ?
                FROM (SELECT now() - make_interval(mins => ?) AS created) written
                """,
                id,
                conversation.getWorkspaceId(),
                conversation.getId(),
                conversation.getAccountId(),
                seq,
                kind,
                redacted,
                toolName,
                seq,
                toolName,
                seq,
                redacted,
                turnId,
                minutesAgo);
        return id;
    }

    private @Nullable Timestamp redactedAt(UUID id) {
        return jdbcTemplate.queryForObject(
                "SELECT redacted_at FROM conversation_entry WHERE id = ?", Timestamp.class, id);
    }

    /** Unredacted answers in another person's conversation: they fill a redaction batch and change nothing else. */
    private List<UUID> fillers(int count) {
        Conversation other = conversations.findOrCreateMain(
                workspace.getId(), accountId(persistUser("ask-entries-batch-filler-" + UUID.randomUUID())));
        return jdbcTemplate.query(
                """
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                                created_at)
                SELECT gen_random_uuid(), ?, ?, ?, s, 'ANSWER', 'APP', 'filler', now()
                FROM generate_series(1, ?) s
                RETURNING id
                """,
                (row, index) -> Objects.requireNonNull(row.getObject(1, UUID.class)),
                workspace.getId(),
                other.getId(),
                other.getAccountId(),
                count);
    }

    /** A summary in the conversation that covers exactly the entry at {@code covered}. */
    private UUID summary(Conversation conversation, long seq, long covered) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                                payload, created_at)
                VALUES (?, ?, ?, ?, ?, 'SUMMARY', 'APP', 'summary',
                        jsonb_build_object('fromSeq', CAST(? AS bigint), 'toSeq', CAST(? AS bigint)), now())
                """,
                id,
                conversation.getWorkspaceId(),
                conversation.getId(),
                conversation.getAccountId(),
                seq,
                covered,
                covered);
        return id;
    }

    /**
     * The statistics say that almost every entry is redacted, as they do once retention has erased most of a
     * deployment's history, and they stay so while the test runs: autovacuum would analyze the new entries within a
     * minute. One statement for all entries took over 150 s under such statistics (#5784).
     */
    @Test
    void shouldEraseEveryEntryAndTellEachConversationOnceWhenAnErasureNamesMoreEntriesThanABindLimit() {
        Conversation thread = conversations.openThread(
                workspace.getId(),
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Parent"))
                        .getId());
        Conversation erased =
                conversations.findOrCreateMain(workspace.getId(), accountId(persistUser("ask-entries-erased-owner")));
        jdbcTemplate.update("""
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                                created_at, redacted_at)
                SELECT gen_random_uuid(), ?, ?, ?, s, 'ANSWER', 'APP', '', now(), now()
                FROM generate_series(1, 5000) s
                """, workspace.getId(), erased.getId(), erased.getAccountId());
        schemaOwner.execute("ALTER TABLE conversation_entry SET (autovacuum_enabled = false)");
        try {
            schemaOwner.execute("ANALYZE conversation_entry");
            eraseMoreEntriesThanABindLimit(thread);
        } finally {
            schemaOwner.execute("ALTER TABLE conversation_entry RESET (autovacuum_enabled)");
        }
    }

    private void eraseMoreEntriesThanABindLimit(Conversation thread) {
        // PostgreSQL refuses a statement with more than 65,535 bind parameters.
        long first = entryRepository.findMaxSeqByWorkspaceIdAndConversationId(workspace.getId(), main.getId()) + 1;
        int messages = 150;
        jdbcTemplate.update(
                """
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                          payload, created_at)
                SELECT gen_random_uuid(), ?, ?, ?, s, CASE WHEN s < ? THEN 'ANSWER' ELSE 'TOOL_RESULT' END, 'APP',
                       'secret',
                       jsonb_build_object('type', 'message', 'id', 'pi-' || s, 'message',
                           jsonb_build_object('role', 'toolResult', 'toolName', 'fetch_context', 'toolCallId', 'c' || s,
                               'content', jsonb_build_array(jsonb_build_object('type', 'text', 'text', 'secret')))),
                       now()
                FROM generate_series(?, ?) s
                """, workspace.getId(), main.getId(), main.getAccountId(), first + messages, first, first + 70_000);
        ConversationEntry inThread =
                entries.append(workspace.getId(), thread.getId(), ConversationLedgerFixtures.hephaestus("Secret"));
        List<UUID> named = jdbcTemplate.query(
                "SELECT id FROM conversation_entry WHERE conversation_id IN (?, ?) AND text = 'secret' OR id = ?",
                (row, index) -> Objects.requireNonNull(row.getObject(1, UUID.class)),
                main.getId(),
                thread.getId(),
                inThread.getId());
        events.clear();

        // The guard: a statement that took minutes would hold the conversations' locks that long.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL statement_timeout = '60s'");
            redaction.redact(named);
        });

        assertThat(named).hasSize(70_002);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM conversation_entry WHERE conversation_id IN (?, ?) AND redacted_at IS NOT NULL"
                                + " AND text = '' AND payload::text NOT ILIKE '%secret%'",
                        Long.class, main.getId(), thread.getId()))
                .isEqualTo(70_002);
        // Only messages change what an open conversation shows, a hundred to a notification.
        assertThat(events.stream(
                        ConversationLedgerEvents.EntryChanged.class,
                        ConversationLedgerEvents.EntryChanged::conversationId,
                        main.getId()))
                .allSatisfy(change -> assertThat(change.accountId()).isEqualTo(main.getAccountId()))
                .extracting(change -> change.entryIds().size())
                .containsExactlyInAnyOrder(
                        ConversationLedgerEvents.EntryChanged.MAX_IDS,
                        messages - ConversationLedgerEvents.EntryChanged.MAX_IDS);
        assertThat(events.stream(
                        ConversationLedgerEvents.EntryChanged.class,
                        ConversationLedgerEvents.EntryChanged::conversationId,
                        thread.getId()))
                .allSatisfy(change -> assertThat(change.accountId()).isEqualTo(main.getAccountId()))
                .extracting(change -> change.entryIds().size())
                .containsExactly(1);
    }

    @Test
    void shouldPublishTheOwnerOfEachConversationWhenOneBatchRedactsTwoAccounts() {
        long secondOwner = accountId(persistUser("ask-entries-second-owner"));
        long workspaceId = workspace.getId();
        Conversation second = conversations.findOrCreateMain(workspaceId, secondOwner);
        var firstMessage =
                entries.append(workspaceId, main.getId(), ConversationLedgerFixtures.hephaestus("First account"));
        var secondMessage =
                entries.append(workspaceId, second.getId(), ConversationLedgerFixtures.hephaestus("Second account"));
        events.clear();

        redaction.redact(List.of(firstMessage.getId(), secondMessage.getId()));

        assertThat(events.stream(
                        ConversationLedgerEvents.EntryChanged.class,
                        ConversationLedgerEvents.EntryChanged::workspaceId,
                        workspaceId))
                .containsExactlyInAnyOrder(
                        new ConversationLedgerEvents.EntryChanged(
                                workspaceId, main.getId(), developerAccountId, List.of(firstMessage.getId())),
                        new ConversationLedgerEvents.EntryChanged(
                                workspaceId, second.getId(), secondOwner, List.of(secondMessage.getId())));
    }

    @Test
    void shouldEraseANewThreadSummaryWhenAMainEntryItsParentFollowsIsErasedDuringItsAttempt() {
        ConversationTurnService.Submission asked = ask(main, "First question");
        ConversationTurnService.Submission followUp = ask(main, "Follow-up asked while the first ran");
        ConversationTurn first = claim(asked);
        ConversationEntry answer =
                ended(first, ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Secret answer"));
        ended(claim(followUp), ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Second answer"));
        // The thread's path reads the first turn's answer before its parent, although the answer has a later seq.
        assertThat(answer.getSeq()).isGreaterThan(followUp.question().getSeq());
        Conversation thread =
                conversations.openThread(workspace.getId(), followUp.question().getId());
        ConversationTurnService.Submission inThread = ask(thread, "Thread question");
        ConversationTurn turn = claim(inThread);
        redaction.redact(List.of(answer.getId()));

        ConversationEntry written = ended(turn, compaction("Secret answer", inThread.question()));

        assertThat(stored(written).getKind()).isEqualTo(ConversationEntry.Kind.SUMMARY);
        assertThat(stored(written).isRedacted()).isTrue();
    }

    @Test
    void shouldEraseEverySlackMessageAndStopSlackTurnsWhenSlackContentIsErased() {
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), "T1", "U1", "D1");
        ConversationTurnService.Submission slack = slackQuestion("From Slack", "3.0");
        ConversationTurnService.Submission app = turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "From the app",
                        UUID.randomUUID().toString(),
                        null,
                        null));

        slackContent.eraseWorkspace(workspace.getId());

        assertThat(stored(slack.question()).isRedacted()).isTrue();
        assertThat(stored(app.question()).isRedacted()).isFalse();
        assertThat(turnRepository.findById(slack.turn().getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.STOPPED);
        assertThat(turnRepository.findById(app.turn().getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(conversationRepository.findById(main.getId()).orElseThrow().getSlackUserId())
                .isNull();
    }

    @Test
    void shouldFindOnlyMessagesWhenTheTreeAlsoHoldsToolResultsSummariesAndRedactedEntries() {
        ConversationEntry answer = entries.append(
                workspace.getId(),
                main.getId(),
                ConversationLedgerFixtures.hephaestus("Rebase before the release branch"));
        ConversationEntry redacted = entries.append(
                workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Rebase secret plan"));
        redaction.redact(List.of(redacted.getId()));
        Conversation thread = conversations.openThread(workspace.getId(), answer.getId());
        ConversationEntry inThread = entries.append(
                workspace.getId(), thread.getId(), ConversationLedgerFixtures.hephaestus("We agreed to rebase weekly"));
        ConversationTurn turn = runningTurn(thread);
        ended(
                turn,
                ConversationLedgerFixtures.toolResult(
                        ConversationLedgerFixtures.piId(), "c1", "fetch_context", "rebase rebase rebase", false));
        entries.append(
                workspace.getId(), main.getId(), summary("Rebase summary", ConversationLedgerFixtures.piIdOf(answer)));

        List<ConversationSearch.SearchHit> all = searches.search(
                workspace.getId(),
                thread.getId(),
                new ConversationSearch.SearchQuery("rebase", ConversationSearch.SearchScope.ALL, null, null, 20),
                EVERY_SURFACE);
        List<ConversationSearch.SearchHit> mainOnly = searches.search(
                workspace.getId(),
                thread.getId(),
                new ConversationSearch.SearchQuery("rebase", ConversationSearch.SearchScope.MAIN, null, null, 20),
                EVERY_SURFACE);
        List<ConversationSearch.SearchHit> recent = searches.search(
                workspace.getId(),
                thread.getId(),
                new ConversationSearch.SearchQuery(null, ConversationSearch.SearchScope.THIS, null, null, 20),
                EVERY_SURFACE);

        assertThat(all)
                .extracting(ConversationSearch.SearchHit::entryId)
                .containsExactlyInAnyOrder(answer.getId(), inThread.getId(), turnQuestion(turn));
        assertThat(mainOnly).extracting(ConversationSearch.SearchHit::entryId).containsExactly(answer.getId());
        assertThat(recent)
                .extracting(ConversationSearch.SearchHit::kind)
                .containsOnly(ConversationEntry.Kind.ANSWER, ConversationEntry.Kind.USER);
    }

    @Test
    void shouldFindOnlyTheMessagesOwnWordsWhenAnAnswerLinksToASource() {
        LinkAnswers answers = linkAnswers();

        assertThat(search("reword"))
                .filteredOn(hit -> hit.entryId().equals(answers.shown()))
                .singleElement()
                .satisfies(hit -> assertThat(hit.excerpt()).contains("Reword").doesNotContain("fixup"));
        assertThat(search(""))
                .filteredOn(hit -> hit.entryId().equals(answers.shown()))
                .extracting(ConversationSearch.SearchHit::excerpt)
                .containsExactly("Reword the title.");
        assertThat(search("fixup")).isEmpty();
        assertThat(search("flaky")).isEmpty();
        assertThat(search("ponderosa")).isEmpty();
        assertThat(search("helper")).isEmpty();
    }

    @Test
    void shouldExportOnlyTheMessagesOwnWordsWhenAnAnswerLinksToASource() {
        LinkAnswers answers = linkAnswers();

        assertThat(accountExport.messages(developerAccountId))
                .filteredOn(message -> message.conversationId().equals(main.getId())
                        && message.author().equals("ANSWER"))
                .extracting(ConversationExportAdapter.Message::text)
                .containsExactly("Reword the title.", "");
        List<JsonNode> exported = exported("conversation_entry");

        assertThat(exported)
                .filteredOn(
                        row -> row.path("id").asString().equals(answers.shown().toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.path("text").asString()).isEqualTo("Reword the title."));
        assertThat(exported)
                .filteredOn(
                        row -> row.path("id").asString().equals(answers.failed().toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.path("text").asString()).isEmpty());
        assertThat(exported.toString()).doesNotContain("fixup", "flaky", "ponderosa", "helper");

        redaction.redact(List.of(answers.shown()));

        assertThat(search("reword")).isEmpty();
        assertThat(exported("conversation_entry").toString()).doesNotContain("Reword the title.", "fixup");
    }

    @Test
    void shouldExportThatAQuestionHadAFile() {
        ConversationTurnService.Submission withFile = turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK,
                        "What is in this file?",
                        "slack:T:D:7.1",
                        "7.1",
                        null,
                        List.of(),
                        true));
        ConversationTurnService.Submission withoutFile = ask(main, "What did we decide?");

        assertThat(exported("conversation_turn"))
                .filteredOn(row -> Set.of(
                                withFile.turn().getId().toString(),
                                withoutFile.turn().getId().toString())
                        .contains(row.path("id").asString()))
                .extracting(
                        row -> row.path("id").asString(),
                        row -> row.path("with_file").asBoolean())
                .containsExactlyInAnyOrder(
                        tuple(withFile.turn().getId().toString(), true),
                        tuple(withoutFile.turn().getId().toString(), false));
    }

    @Test
    void shouldSearchThroughTheFullTextIndexWhenTheConversationHoldsManyMessages() throws Exception {
        LinkAnswers answers = linkAnswers();
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(jdbcTemplate);
        named.update(
                """
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,
                    search_text,created_at)
                SELECT gen_random_uuid(), :workspaceId, :conversationId, :accountId, 100000 + n, 'ANSWER', 'APP',
                       'filler message ' || n, 'filler message ' || n, now()
                FROM generate_series(1, 5000) AS n
                """,
                new MapSqlParameterSource()
                        .addValue("workspaceId", workspace.getId())
                        .addValue("conversationId", main.getId())
                        .addValue("accountId", main.getAccountId()));
        schemaOwner.execute("ANALYZE conversation_entry");
        String search = ConversationEntryRepository.class
                .getMethod(
                        "searchByWorkspaceId",
                        Long.class,
                        Collection.class,
                        Collection.class,
                        ConversationSearch.SearchQuery.class,
                        Instant.class)
                .getAnnotation(Query.class)
                .value()
                .replaceAll(":#\\{#search\\.(\\w+)\\(\\)}", ":$1");

        List<@Nullable String> plan = named.queryForList(
                "EXPLAIN " + search,
                new MapSqlParameterSource()
                        .addValue("workspaceId", workspace.getId())
                        .addValue("conversationIds", List.of(main.getId()))
                        .addValue("surfaces", List.of("APP", "SLACK", "SYSTEM"))
                        .addValue("query", "reword", Types.VARCHAR)
                        .addValue("before", null, Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("after", null, Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("removedAt", null, Types.TIMESTAMP_WITH_TIMEZONE),
                String.class);

        assertThat(String.join("\n", plan)).contains("ix_conversation_entry_text_search");
        assertThat(search("reword"))
                .extracting(ConversationSearch.SearchHit::entryId)
                .contains(answers.shown());
    }

    /** #7710: what a person concluded holds none of the words that they remember. */
    @Test
    void shouldReturnTheTalkAroundAHitInItsOrderWhenOnlyTheFirstMessageHoldsTheWords() {
        List<UUID> talk = talk(
                main,
                "2026-09-16T08:14:00Z",
                "What does SKIP LOCKED do?",
                "It steps over a locked row. Why is that fine for your worker?",
                "Because the mails don't depend on each other.",
                "Right. Each mail stands alone.");
        talk(main, "2026-09-18T08:14:00Z", "Another day, another question", "And its answer");

        assertThat(search("SKIP LOCKED"))
                .extracting(ConversationSearch.SearchHit::entryId)
                .containsExactlyElementsOf(talk);
    }

    @Test
    void shouldFindAMessageWithAnyOfTheWordsUnlessTheQueryHasAnOperator() {
        List<UUID> talk =
                talk(main, "2026-09-17T08:14:00Z", "Is it dangerous that our client retries a request?", "It can be.");

        for (String query :
                List.of("retries retry September", "retry OR retries", "\"client retries\"", "retries -September")) {
            assertThat(search(query))
                    .as(query)
                    .extracting(ConversationSearch.SearchHit::entryId)
                    .containsExactlyElementsOf(talk);
        }
        for (String query : List.of("\"retries client\"", "retries -client", "retry September")) {
            assertThat(search(query)).as(query).isEmpty();
        }
    }

    /** A neighbour passes the same checks as a hit. */
    @Test
    void shouldLeaveOutEachNeighbourThatASearchMayNotReturn() {
        List<UUID> talk = talk(main, "2026-09-16T08:14:00Z", "What does ponderosa do?", "An erased answer", "Kept");
        redaction.redact(List.of(talk.get(1)));
        Conversation foreign =
                conversations.findOrCreateMain(workspace.getId(), accountId(persistUser("ask-entries-neighbour")));
        talk(foreign, "2026-09-16T08:15:00Z", "Another person's words");
        List<UUID> inSlack = talk(main, "2026-09-16T08:20:00Z", "Written in Slack", "An answer without a basis");
        jdbcTemplate.update("UPDATE conversation_entry SET surface = 'SLACK' WHERE id = ?", inSlack.getFirst());
        jdbcTemplate.update("UPDATE conversation_entry SET basis_id = NULL WHERE id = ?", inSlack.getLast());

        assertThat(search("ponderosa"))
                .extracting(ConversationSearch.SearchHit::entryId)
                .containsExactly(talk.getFirst(), talk.getLast(), inSlack.getFirst());
        assertThat(searches.search(
                        workspace.getId(),
                        main.getId(),
                        new ConversationSearch.SearchQuery("Slack", ConversationSearch.SearchScope.ALL, null, null, 20),
                        ConversationTurn.Surface.SLACK.readable()))
                .extracting(ConversationSearch.SearchHit::entryId)
                .containsExactly(inSlack.getFirst());
        assertThat(searches.search(
                        workspace.getId(),
                        main.getId(),
                        new ConversationSearch.SearchQuery(
                                "ponderosa",
                                ConversationSearch.SearchScope.ALL,
                                Instant.parse("2026-09-16T08:15:30Z"),
                                null,
                                20),
                        EVERY_SURFACE))
                .extracting(ConversationSearch.SearchHit::entryId)
                .containsExactly(talk.getFirst());

        jdbcTemplate.update("UPDATE conversation_entry SET search_text = 'An erased answer' WHERE id = ?", talk.get(1));
        assertThat(search("ponderosa"))
                .extracting(ConversationSearch.SearchHit::entryId)
                .contains(talk.getFirst(), talk.getLast())
                .doesNotContain(talk.get(1));
    }

    @Test
    void shouldLeaveOutAnAnswerNearAHitWhenItsHistoryEnded() {
        List<UUID> talk = talk(main, "2026-09-16T08:14:00Z", "What does ponderosa do?", "An old answer", "Kept");
        jdbcTemplate.update("UPDATE conversation SET scope_epoch = scope_epoch + 1 WHERE id = ?", main.getId());

        assertThat(search("ponderosa"))
                .extracting(ConversationSearch.SearchHit::entryId)
                .containsExactly(talk.getFirst(), talk.getLast());
    }

    /** A digest is a hit, and the messages around it do not take its place. */
    @Test
    void shouldReturnADigestWithTheMessagesAroundItWhenOnlyTheDigestHoldsTheWord() {
        List<UUID> talk = talk(main, "2026-09-16T08:14:00Z", "Before", "Your week with ponderosa", "Thanks");
        jdbcTemplate.update("UPDATE conversation_entry SET kind = 'DIGEST' WHERE id = ?", talk.get(1));

        assertThat(search("ponderosa"))
                .extracting(ConversationSearch.SearchHit::entryId)
                .containsExactlyElementsOf(talk);
    }

    @Test
    void shouldReturnAtMostTheLimitWhenEachHitHasATalkAroundIt() {
        for (int day = 10; day < 20; day++) {
            talk(main, "2026-09-" + day + "T08:14:00Z", "Before", "A ponderosa", "After", "x".repeat(2_000));
        }

        List<ConversationSearch.SearchHit> hits = search("ponderosa");

        assertThat(hits).hasSize(ConversationSearch.MAX_SEARCH_HITS).doesNotHaveDuplicates();
        assertThat(hits).allSatisfy(hit -> assertThat(hit.excerpt()).hasSizeLessThanOrEqualTo(300));
        assertThat(searches.search(
                        workspace.getId(),
                        main.getId(),
                        new ConversationSearch.SearchQuery(
                                "ponderosa", ConversationSearch.SearchScope.ALL, null, null, 2),
                        EVERY_SURFACE))
                .extracting(ConversationSearch.SearchHit::excerpt)
                .containsExactly("A ponderosa", "A ponderosa");
    }

    /** Messages of the person and Hephaestus in turn, one minute apart. */
    private List<UUID> talk(Conversation conversation, String start, String... texts) {
        List<UUID> ids = new ArrayList<>();
        for (String text : texts) {
            UUID id = UUID.randomUUID();
            boolean question = ids.size() % 2 == 0;
            jdbcTemplate.update(
                    """
                    INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,
                        search_text,created_at,basis_id)
                    SELECT ?,c.workspace_id,c.id,c.account_id,
                        1 + COALESCE((SELECT max(e.seq) FROM conversation_entry e WHERE e.conversation_id = c.id), 0),
                        ?,'APP',?,?,?,?
                    FROM conversation c WHERE c.id = ?
                    """,
                    id,
                    question ? "USER" : "ANSWER",
                    text,
                    text,
                    Timestamp.from(Instant.parse(start).plusSeconds(60L * ids.size())),
                    question ? null : UUID.randomUUID(),
                    conversation.getId());
            ids.add(id);
        }
        return ids;
    }

    private UUID turnQuestion(ConversationTurn turn) {
        return entryRepository.findStimulus(turn.getWorkspaceId(), turn.getId()).getId();
    }

    private record LinkAnswers(UUID shown, UUID failed) {}

    /** A text block and a successful result link, then a thought and a failed problem link. */
    private LinkAnswers linkAnswers() {
        ConversationTurn turn = runningTurn(main);
        ArrayNode shownContent = JsonNodeFactory.instance.arrayNode();
        shownContent.addObject().put("type", "text").put("text", "Reword the title.");
        shownContent
                .addObject()
                .put("type", "toolCall")
                .put("id", "link-shown")
                .put("name", "link_result")
                .putObject("arguments")
                .put("resultId", UUID.randomUUID().toString())
                .put("text", "Squash the fixup commits");
        ArrayNode failedContent = JsonNodeFactory.instance.arrayNode();
        failedContent.addObject().put("type", "thinking").put("thinking", "The ponderosa pipeline is slow");
        failedContent
                .addObject()
                .put("type", "toolCall")
                .put("id", "link-failed")
                .put("name", "link_problem")
                .putObject("arguments")
                .put("problemId", UUID.randomUUID().toString())
                .put("text", "Rename the flaky helper");
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.message(
                                        ConversationLedgerFixtures.piId(), "assistant", shownContent),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(), "link-shown", "link_result", "Shown", false),
                                ConversationLedgerFixtures.message(
                                        ConversationLedgerFixtures.piId(), "assistant", failedContent),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "link-failed",
                                        "link_problem",
                                        "No such problem",
                                        true)),
                        null,
                        null));
        List<ConversationEntry> answers = entryRepository.findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                workspace.getId(), turn.getId(), ConversationEntry.Kind.ANSWER);
        assertThat(answers).extracting(ConversationEntry::getText).containsExactly("Reword the title.", "");
        assertThat(answers).extracting(ConversationEntry::getSearchText).containsExactly("Reword the title.", "");
        return new LinkAnswers(answers.getFirst().getId(), answers.getLast().getId());
    }

    private List<ConversationSearch.SearchHit> search(String query) {
        return searches.search(
                workspace.getId(),
                main.getId(),
                new ConversationSearch.SearchQuery(query, ConversationSearch.SearchScope.ALL, null, null, 20),
                EVERY_SURFACE);
    }

    /** The rows of one store about the developer, as the person-data export writes them. */
    private List<JsonNode> exported(String storeName) {
        PersonDataContributor store = personDataCatalog.contributors().stream()
                .filter(contributor -> contributor.store().equals(storeName))
                .findFirst()
                .orElseThrow();
        PersonScope scope = new PersonScope(developerAccountId, List.of(), List.of());
        return PersonDataBundles.records(store, store.select(scope), scope);
    }

    private ConversationTurnService.Submission slackQuestion(String text, String ts) {
        return slackQuestion(main, text, ts);
    }

    private ConversationTurnService.Submission slackQuestion(Conversation conversation, String text, String ts) {
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK, text, "slack:T:D:" + ts, ts, null));
    }

    private ConversationTurn runningTurn(Conversation conversation) {
        return claim(ask(conversation, "What did we decide?"));
    }

    private ConversationTurnService.Submission ask(Conversation conversation, String text) {
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, UUID.randomUUID().toString(), null, null));
    }

    /** Ends the turn with the Pi entry its host appended, and returns the stored entry. */
    private ConversationEntry ended(ConversationTurn turn, JsonNode piEntry) {
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, List.of(piEntry), null, null));
        return ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId())
                .getLast();
    }

    private ConversationTurn claim(ConversationTurnService.Submission submission) {
        ConversationTurn claimed = claims.claimNext().orElseThrow();
        assertThat(claimed.getId()).isEqualTo(submission.turn().getId());
        return claimed;
    }

    /** A {@code search_conversation} result as the end of a turn carries it: the worker's hits as JSON text. */
    private static ObjectNode searchResult(ConversationEntry hit, String excerpt) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.putArray("hits")
                .addObject()
                .put("entryId", hit.getId().toString())
                .put("branch", "main")
                .put("excerpt", excerpt);
        return ConversationLedgerFixtures.toolResult(
                ConversationLedgerFixtures.piId(), "search-1", "search_conversation", response.toString(), false);
    }

    /** A compaction the host appends that keeps the conversation from {@code firstKept} on. */
    private static ObjectNode compaction(String summary, ConversationEntry firstKept) {
        return ConversationLedgerFixtures.compaction(
                ConversationLedgerFixtures.piId(), summary, ConversationLedgerFixtures.piIdOf(firstKept));
    }

    /** A summary that an attempt wrote, with a basis that read nothing. */
    private static ConversationEntryDraft summary(String text, String firstKeptEntryId) {
        return new ConversationEntryDraft(
                        ConversationEntry.Kind.SUMMARY,
                        ConversationEntry.Surface.APP,
                        text,
                        ConversationLedgerFixtures.compaction(
                                ConversationLedgerFixtures.piId(), text, firstKeptEntryId),
                        null,
                        null,
                        null)
                .withBasis(UUID.randomUUID());
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            if (!release.await(30, TimeUnit.SECONDS)) throw new AssertionError("The test never released the holder");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
