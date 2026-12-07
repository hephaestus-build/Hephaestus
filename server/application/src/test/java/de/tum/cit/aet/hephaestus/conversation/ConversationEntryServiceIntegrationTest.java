package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.conversation.adapter.ConversationPersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.slack.retention.SlackWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import jakarta.persistence.EntityManager;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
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
    private ConversationHistoryDeletion historyDeletion;

    @Autowired
    private ConversationTimeline timeline;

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
    private SlackWorkspaceContentEraser slackContent;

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
    private RestoredConversationDeletions restoredDeletes;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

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
    void shouldDeleteTheWholeConversationAndReplayItsJournalAgainstTheRestoredTree() {
        jdbcTemplate.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", developerAccountId);
        ConversationTurnService.Submission asked = ask(main, "Whole secret");
        ConversationEntry answer = ended(
                claim(asked),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "About the whole secret"));
        Conversation thread = conversations.openThread(workspace.getId(), answer.getId());
        ConversationTurnService.Submission inThread = ask(thread, "Thread secret");
        entries.deleteMessage(workspace.getId(), asked.question().getId());
        ConversationTurn running = claims.claim(inThread.turn());
        UUID runId = Objects.requireNonNull(running.getRunId());
        UUID callId = UUID.randomUUID();
        assertThat(jdbcTemplate.update("""
                        INSERT INTO llm_usage_event (id, workspace_id, run_id, lease_epoch, call_state, job_type,
                            source_type, source_id, source_attempt, model_kind, pricing_state, funding_source,
                            cost_usd, started_at, occurred_at)
                        SELECT ?, workspace_id, id, lease_epoch, 'OPEN', 'CONVERSATION_TURN',
                            'CONVERSATION_TURN', ?, ?, 'CHAT', 'PRICED', 'INSTANCE', 0, now(), now()
                        FROM agent_run WHERE id = ? AND state = 'LEASED'
                        """, callId, running.getId(), running.getAttempt(), runId))
                .isOne();

        long deletedEpoch = timeline.scopeEpoch(workspace.getId(), developerAccountId) + 1;
        var recordedEntries = Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            historyDeletion.deleteConversation(workspace.getId(), developerAccountId);
            var _ = assertEmptySuccessor(deletedEpoch);
            assertRunAndCallClosed(runId, callId);
            var ids = jdbcTemplate.queryForList(
                    """
                    SELECT jsonb_array_elements_text(refs -> 'entryIds')::uuid
                    FROM privacy_journal WHERE kind = 'CONVERSATION_ENTRIES_DELETED'
                      AND (refs ->> 'workspaceId')::bigint = ? AND jsonb_exists(refs -> 'conversationIds', ?)
                    """, UUID.class, workspace.getId(), main.getId().toString());
            assertThat(ids)
                    .contains(
                            asked.question().getId(),
                            answer.getId(),
                            inThread.question().getId());
            // Return to the database state before this delete, as a restored backup would.
            status.setRollbackOnly();
            return ids;
        }));

        // The recorder still holds the event from the rolled-back delete.
        long priorEvents = events.stream(
                        ConversationLedgerEvents.AttemptTakenBack.class,
                        ConversationLedgerEvents.AttemptTakenBack::turnId,
                        running.getId())
                .count();
        restoredDeletes.deleteAgain(workspace.getId(), recordedEntries, List.of(), List.of(main.getId()));
        assertThat(events.stream(
                                ConversationLedgerEvents.AttemptTakenBack.class,
                                ConversationLedgerEvents.AttemptTakenBack::turnId,
                                running.getId())
                        .skip(priorEvents)
                        .map(ConversationLedgerEvents.AttemptTakenBack::attempt))
                .containsExactly(running.getAttempt());
        assertWholeTreeGone(thread, inThread);
        assertRunAndCallClosed(runId, callId);
        UUID successor = assertEmptySuccessor(deletedEpoch);

        restoredDeletes.deleteAgain(workspace.getId(), recordedEntries, List.of(), List.of(main.getId()));
        historyDeletion.deleteConversation(workspace.getId(), developerAccountId);
        assertWholeTreeGone(thread, inThread);
        assertThat(assertEmptySuccessor(deletedEpoch)).isEqualTo(successor);
        assertThat(recordedDeletes(asked.question().getId()))
                .as("recovery records no new facts")
                .isZero();
    }

    /** The fence settles the in-flight call; the turn's delete then removes its run (forget_conversation_turn_run). */
    private void assertRunAndCallClosed(UUID runId, UUID callId) {
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM agent_run WHERE id = ?", Integer.class, runId))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT call_state FROM llm_usage_event WHERE id = ?", String.class, callId))
                .isEqualTo("SETTLED");
    }

    @Test
    void shouldKeepAListedConversationWithAnUnlistedRestoredEntry() {
        ConversationTurnService.Submission named = ask(main, "Delete this question.");
        ConversationTurnService.Submission kept = ask(main, "Keep this question.");

        restoredDeletes.deleteAgain(
                workspace.getId(), List.of(named.question().getId()), List.of(), List.of(main.getId()));

        assertThat(conversationRepository.findById(main.getId())).isPresent();
        assertThat(stored(named.question()).isRedacted()).isTrue();
        assertThat(stored(kept.question()).getText()).isEqualTo("Keep this question.");
    }

    private void assertWholeTreeGone(Conversation thread, ConversationTurnService.Submission inThread) {
        assertThat(conversationRepository.findAllById(List.of(main.getId(), thread.getId())))
                .isEmpty();
        assertThat(entryRepository.findById(inThread.question().getId())).isEmpty();
        assertThat(turnRepository.findById(inThread.turn().getId())).isEmpty();
    }

    private UUID assertEmptySuccessor(long epoch) {
        long workspaceId = workspace.getId();
        Conversation successor =
                conversationRepository.findMain(workspaceId, developerAccountId).orElseThrow();
        assertThat(successor.getId()).isNotEqualTo(main.getId());
        assertThat(successor.getScopeEpoch()).isEqualTo(epoch);
        assertThat(timeline.conversation(workspaceId, developerAccountId, true, false))
                .isEqualTo(ConversationDTO.emptyAt(epoch, true, false));
        assertThat(timeline.entries(workspaceId, developerAccountId, null, 2).content())
                .isEmpty();
        return successor.getId();
    }

    @Test
    void shouldChangeNothingWhenRecoveryReplaysAConversationDeleteForAnotherOrAPurgedWorkspace() {
        ConversationTurnService.Submission asked = ask(main, "Kept words");
        UUID question = asked.question().getId();

        restoredDeletes.deleteAgain(workspace.getId() + 1_000_000, List.of(question), List.of(question), List.of());
        assertThat(stored(asked.question()).isRedacted())
                .as("another workspace's fact")
                .isFalse();

        lifecycle.purgeWorkspace(workspace.getWorkspaceSlug());
        restoredDeletes.deleteAgain(workspace.getId(), List.of(question), List.of(), List.of(main.getId()));
        assertThat(entryRepository.findById(question))
                .as("a purged workspace holds nothing to delete")
                .isEmpty();
    }

    private int recordedDeletes(UUID entry) {
        return Objects.requireNonNull(schemaOwner.queryForObject(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'CONVERSATION_ENTRIES_DELETED'"
                        + " AND (refs ->> 'workspaceId')::bigint = ? AND jsonb_exists(refs -> 'entryIds', ?)",
                Integer.class,
                workspace.getId(),
                entry.toString()));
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

        List<ConversationEntryService.SearchHit> all = entries.search(
                workspace.getId(),
                thread.getId(),
                new ConversationEntryService.SearchQuery(
                        "rebase", ConversationEntryService.SearchScope.ALL, null, null, 20));
        List<ConversationEntryService.SearchHit> mainOnly = entries.search(
                workspace.getId(),
                thread.getId(),
                new ConversationEntryService.SearchQuery(
                        "rebase", ConversationEntryService.SearchScope.MAIN, null, null, 20));
        List<ConversationEntryService.SearchHit> recent = entries.search(
                workspace.getId(),
                thread.getId(),
                new ConversationEntryService.SearchQuery(
                        null, ConversationEntryService.SearchScope.THIS, null, null, 20));

        assertThat(all)
                .extracting(ConversationEntryService.SearchHit::entryId)
                .containsExactlyInAnyOrder(answer.getId(), inThread.getId());
        assertThat(all).allSatisfy(hit -> assertThat(hit.excerpt()).containsIgnoringCase("rebase"));
        assertThat(mainOnly)
                .extracting(ConversationEntryService.SearchHit::entryId)
                .containsExactly(answer.getId());
        assertThat(recent)
                .extracting(ConversationEntryService.SearchHit::kind)
                .containsOnly(ConversationEntry.Kind.ANSWER, ConversationEntry.Kind.USER);
    }

    @Test
    void shouldFindTheWordsOfALinkCallThatSucceededWhenTheAnswerHasNoOtherText() {
        LinkAnswers answers = linkAnswers();

        List<ConversationEntryService.SearchHit> linked = search("fixup");

        assertThat(linked)
                .extracting(ConversationEntryService.SearchHit::entryId)
                .containsExactly(answers.shown());
        assertThat(linked.getFirst().excerpt()).contains("Squash the fixup commits");
        assertThat(search("flaky")).isEmpty();
        assertThat(search("ponderosa")).isEmpty();
        assertThat(search("helper")).isEmpty();
    }

    @Test
    void shouldExportTheWordsOfALinkCallThatSucceededAndEraseThemWithTheAnswer() {
        LinkAnswers answers = linkAnswers();

        List<JsonNode> exported = exportOwnEntries();

        assertThat(exported)
                .filteredOn(
                        row -> row.path("id").asString().equals(answers.shown().toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.path("text").asString()).isEqualTo("Squash the fixup commits"));
        assertThat(exported)
                .filteredOn(
                        row -> row.path("id").asString().equals(answers.failed().toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.path("text").asString()).isEmpty());
        assertThat(exported.toString()).doesNotContain("flaky", "ponderosa", "helper");

        redaction.redact(List.of(answers.shown()));

        assertThat(search("fixup")).isEmpty();
        assertThat(exportOwnEntries().toString()).doesNotContain("fixup");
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
                        String.class,
                        Instant.class,
                        Instant.class,
                        int.class)
                .getAnnotation(Query.class)
                .value();

        List<@Nullable String> plan = named.queryForList(
                "EXPLAIN " + search,
                new MapSqlParameterSource()
                        .addValue("workspaceId", workspace.getId())
                        .addValue("conversationIds", List.of(main.getId()))
                        .addValue("query", "fixup", Types.VARCHAR)
                        .addValue("before", null, Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("after", null, Types.TIMESTAMP_WITH_TIMEZONE)
                        .addValue("limit", 20),
                String.class);

        assertThat(String.join("\n", plan)).contains("ix_conversation_entry_text_search");
        assertThat(search("fixup"))
                .extracting(ConversationEntryService.SearchHit::entryId)
                .containsExactly(answers.shown());
    }

    /** Two of Hephaestus's answers in one turn that have no text blocks. */
    private record LinkAnswers(UUID shown, UUID failed) {}

    /**
     * Ends a turn with an answer whose only content is a {@code link_result} call that succeeded, and an answer that
     * thinks and calls {@code link_problem}, which fails.
     */
    private LinkAnswers linkAnswers() {
        ConversationTurn turn = runningTurn(main);
        ArrayNode shownContent = JsonNodeFactory.instance.arrayNode();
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
        assertThat(answers).extracting(ConversationEntry::getText).containsExactly("", "");
        return new LinkAnswers(answers.getFirst().getId(), answers.getLast().getId());
    }

    private List<ConversationEntryService.SearchHit> search(String query) {
        return entries.search(
                workspace.getId(),
                main.getId(),
                new ConversationEntryService.SearchQuery(
                        query, ConversationEntryService.SearchScope.ALL, null, null, 20));
    }

    /** The developer's own Hephaestus messages as the person-data export writes them. */
    private List<JsonNode> exportOwnEntries() {
        PersonDataContributor store = personDataCatalog.contributors().stream()
                .filter(contributor -> contributor.store().equals("conversation_entry"))
                .findFirst()
                .orElseThrow();
        PersonScope scope = new PersonScope(developerAccountId, List.of(), List.of());
        return store.export(store.select(scope), scope);
    }

    private ConversationTurnService.Submission slackQuestion(String text, String ts) {
        return turns.submit(
                workspace.getId(),
                main.getId(),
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
}
