package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * A developer deletes their whole conversation in a workspace: every entry of its main conversation and threads is
 * erased with its copies and derived answers, the app shows the conversation as empty, and one journal fact lets a
 * restore delete it again.
 */
class ConversationDeletionIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** Every surface, as the app reads the thread list. */
    private static final List<String> EVERY_SURFACE =
            Stream.of(ConversationEntry.Surface.values()).map(Enum::name).toList();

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
    private ConversationDeletions deletions;

    @Autowired
    private ConversationTimeline timeline;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private RestoredConversationDeletions restored;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final JdbcTemplate schemaOwner = PostgreSQLTestContainer.ownerJdbc();

    private Workspace workspace;
    private Workspace elsewhere;
    private long developerAccountId;
    private long colleagueAccountId;
    private Conversation main;

    @BeforeEach
    void setUpLedger() {
        User developer = persistUser("delete-all-developer");
        User colleague = persistUser("delete-all-colleague");
        workspace = createWorkspace("delete-all", "Hephaestus", "delete-all-org", AccountType.ORG, developer);
        elsewhere = createWorkspace("delete-all-else", "Hephaestus", "delete-all-else-org", AccountType.ORG, developer);
        ensureMembership(workspace, colleague, Membership.WorkspaceRole.MEMBER);
        developerAccountId = accountId(developer);
        colleagueAccountId = accountId(colleague);
        main = conversations.findOrCreateMain(workspace.getId(), developerAccountId);
    }

    /** A question with its answer, a summary, a thread with a search result, and a question that nobody answered yet. */
    private Tree history(Workspace in, Conversation conversation, boolean withWaiting) {
        List<ConversationEntry> all = new ArrayList<>();
        ConversationTurnService.Submission asked = ask(in, conversation, "Rebase secret");
        ConversationTurn answering = claim(asked);
        // The host reads the turn's context, which binds the question to the attempt's basis.
        paths.forTurn(in.getId(), answering.getId(), ZoneOffset.UTC);
        ConversationEntry answer = ended(
                in,
                answering,
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Noted the Rebase secret"));
        ConversationEntry covering = entries.append(
                in.getId(),
                conversation.getId(),
                summary("Asked about the rebase secret", ConversationLedgerFixtures.piIdOf(answer)));
        Conversation thread = conversations.openThread(in.getId(), answer.getId());
        ConversationEntry copy =
                ended(in, claim(ask(in, thread, "In the thread")), searchResult(asked.question(), "Rebase secret"));
        all.addAll(List.of(asked.question(), answer, covering, copy));
        @Nullable ConversationTurn waiting = null;
        if (withWaiting) {
            // Last: the next claim of a test takes the oldest queued turn of any conversation.
            ConversationTurnService.Submission queued = ask(in, conversation, "Nobody answered this yet");
            all.add(queued.question());
            waiting = queued.turn();
        }
        return new Tree(conversation, thread, all, waiting, asked.question());
    }

    private record Tree(
            Conversation main,
            Conversation thread,
            List<ConversationEntry> entries,
            @Nullable ConversationTurn waiting,
            ConversationEntry question) {
        ConversationTurn queued() {
            return Objects.requireNonNull(waiting);
        }
    }

    @Test
    void shouldRefuseALinkAReplyAndAVoteOnAnUnpublishedSystemMessage() {
        var hidden = systemAnswer("STOPPED");
        long ws = workspace.getId();
        UUID id = hidden.getId();

        assertThatThrownBy(() -> timeline.thread(ws, developerAccountId, id, null, 10))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> timeline.requireOwnedEntry(ws, developerAccountId, id))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> conversations.openThread(ws, id)).isInstanceOf(ConversationRejectedException.class);
        assertThatThrownBy(() -> entries.vote(ws, id, ConversationEntry.Vote.HELPFUL))
                .isInstanceOf(ConversationRejectedException.class);
        assertThat(entryRepository.findLatestAnswerAt(ws, main.getId())).isNull();
    }

    @Test
    void shouldKeepAnErasedRecapsRepliesWithoutCountingItAsUnread(@Autowired ConversationRedaction redaction) {
        var recap = systemAnswer("DONE");
        long ws = workspace.getId();
        var thread = conversations.openThread(ws, recap.getId());
        ask(workspace, thread, "Which example?");
        assertThat(entryRepository.findLatestAnswerAt(ws, main.getId())).isNotNull();
        entries.vote(ws, recap.getId(), ConversationEntry.Vote.HELPFUL);

        redaction.redact(List.of(recap.getId()));

        assertThat(entryRepository.findLatestAnswerAt(ws, main.getId())).isNull();
        assertThat(entryRepository.isShown(ws, recap.getId())).isTrue();
    }

    private ConversationEntry systemAnswer(String status) {
        UUID turn = UUID.randomUUID();
        schemaOwner.update(
                """
                WITH ended AS (
                    INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, stop_reason, ended_at)
                    VALUES (gen_random_uuid(), ?, 'TURN', 'BACKGROUND', ?, 'ENDED', ?, now()) RETURNING id, workspace_id
                )
                INSERT INTO conversation_turn (id, conversation_id, workspace_id, account_id, run_id, created_at,
                                                request_id, surface, status, finished_at)
                SELECT ?, ?, workspace_id, ?, id, now(), ?, 'SYSTEM', ?, now() FROM ended
                """,
                workspace.getId(),
                "conversation:" + main.getId(),
                status.equals("DONE") ? "COMPLETED" : "CANCELLED",
                turn,
                main.getId(),
                developerAccountId,
                turn.toString(),
                status);
        return entries.append(
                workspace.getId(),
                main.getId(),
                new ConversationEntryDraft(
                        ConversationEntry.Kind.ANSWER,
                        ConversationEntry.Surface.SYSTEM,
                        "Earlier message",
                        null,
                        turn,
                        null,
                        null));
    }

    @Test
    void shouldRemoveOnlyTheWorkspaceMessagesAndLeaveTheAccountsCheckIn(
            @Autowired WorkspaceLifecycleService lifecycle) {
        var weekly =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.serverMessage("weekly"));
        assertThat(timeline.liveEntry(workspace.getId(), developerAccountId, weekly.getId()))
                .hasValueSatisfying(message -> {
                    assertThat(message.used()).isNull();
                    assertThat(message.turnStatus()).isNull();
                    assertThat(message.links()).isEmpty();
                });
        UUID checkIn = UUID.randomUUID();
        schemaOwner.update("""
                INSERT INTO mentor_check_in (id, account_id, request_id, weekday, local_time, time_zone, state, revision,
                                             created_at, updated_at)
                VALUES (?, ?, gen_random_uuid(), 'MONDAY', '09:00', 'Europe/Berlin', 'ACTIVE', 1, now(), now())
                """, checkIn, developerAccountId);
        lifecycle.purgeWorkspace(workspace.getWorkspaceSlug());
        assertThat(schemaOwner.queryForList(
                        "SELECT id FROM conversation_entry WHERE id = ?", UUID.class, weekly.getId()))
                .isEmpty();
        assertThat(schemaOwner.queryForList(
                        "SELECT id FROM mentor_check_in WHERE account_id = ? AND id = ?",
                        UUID.class,
                        developerAccountId,
                        checkIn))
                .containsExactly(checkIn);
    }

    @Test
    void shouldEraseEveryEntryWithItsCopiesAndStopTheTurnsWhenTheDeveloperDeletesTheConversation() {
        var weekly =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.serverMessage("weekly"));
        Tree tree = history(workspace, main, true);
        assertThat(tree.entries())
                .allSatisfy(entry -> assertThat(stored(entry).isRedacted())
                        .as("before the delete")
                        .isFalse());

        deletions.delete(workspace.getId(), developerAccountId);

        assertThat(stored(weekly).isRedacted()).isTrue();
        assertThat(stored(weekly).getText()).isEmpty();
        assertThat(tree.entries()).allSatisfy(entry -> {
            assertThat(stored(entry).isRedacted()).as(entry.getKind().name()).isTrue();
            assertThat(stored(entry).getText()).isEmpty();
        });
        assertThat(payload(tree.entries().get(3)).toString()).doesNotContain("Rebase secret");
        // The answer derives from the question that its attempt read, and the summary and the search result copy it.
        assertThat(unredactedIn(tree.main(), tree.thread())).isZero();
        assertThat(turnRepository.findById(tree.queued().getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.STOPPED);
        assertThat(journalFacts(workspace, developerAccountId)).isEqualTo(1);
        Conversation cleared = conversationRepository.findById(main.getId()).orElseThrow();
        assertThat(cleared.getClearedThrough()).isNotNull();
        assertThat(journalThrough(workspace, developerAccountId)).isEqualTo(cleared.getClearedThrough());
        assertThat(entryRepository.hasShownInTree(workspace.getId(), main.getId()))
                .as("the app shows no placeholder of the deleted conversation")
                .isFalse();
        assertThat(entryRepository.findShownBefore(workspace.getId(), main.getId(), Long.MAX_VALUE, 50))
                .isEmpty();
        assertThat(entryRepository.findShownBefore(
                        workspace.getId(), tree.thread().getId(), Long.MAX_VALUE, 50))
                .isEmpty();
        assertThat(entryRepository.findThreadSummariesOfMain(workspace.getId(), main.getId(), EVERY_SURFACE, true, 50))
                .as("the thread of a deleted conversation is not listed")
                .isEmpty();
    }

    @Test
    void shouldLeaveAnotherAccountInTheSameWorkspaceUnchanged() {
        Tree mine = history(workspace, main, false);
        Conversation colleaguesMain = conversations.findOrCreateMain(workspace.getId(), colleagueAccountId);
        Tree theirs = history(workspace, colleaguesMain, true);

        deletions.delete(workspace.getId(), developerAccountId);

        assertThat(theirs.entries())
                .allSatisfy(entry -> assertThat(stored(entry).isRedacted())
                        .as(entry.getKind().name())
                        .isFalse());
        assertThat(turnRepository
                        .findById(theirs.queued().getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(conversationRepository
                        .findById(colleaguesMain.getId())
                        .orElseThrow()
                        .getClearedThrough())
                .isNull();
        assertThat(journalFacts(workspace, colleagueAccountId)).isZero();
        assertThat(mine.entries())
                .allSatisfy(entry -> assertThat(stored(entry).isRedacted())
                        .as(entry.getKind().name())
                        .isTrue());
        assertThat(entryRepository.findShownBefore(workspace.getId(), colleaguesMain.getId(), Long.MAX_VALUE, 50))
                .extracting(ConversationEntry::getId)
                .contains(theirs.question().getId());
    }

    @Test
    void shouldLeaveTheSameAccountInAnotherWorkspaceUnchanged() {
        Tree mine = history(workspace, main, false);
        Conversation otherMain = conversations.findOrCreateMain(elsewhere.getId(), developerAccountId);
        Tree there = history(elsewhere, otherMain, true);

        deletions.delete(workspace.getId(), developerAccountId);

        assertThat(there.entries())
                .allSatisfy(entry -> assertThat(stored(entry).isRedacted())
                        .as(entry.getKind().name())
                        .isFalse());
        assertThat(turnRepository.findById(there.queued().getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(conversationRepository
                        .findById(otherMain.getId())
                        .orElseThrow()
                        .getClearedThrough())
                .isNull();
        assertThat(journalFacts(elsewhere, developerAccountId)).isZero();
        assertThat(journalFacts(workspace, developerAccountId)).isEqualTo(1);
        assertThat(mine.entries())
                .allSatisfy(entry -> assertThat(stored(entry).isRedacted())
                        .as(entry.getKind().name())
                        .isTrue());
    }

    @Test
    void shouldChangeNothingWhenTheDeveloperDeletesAnEmptyConversationAgain() {
        history(workspace, main, false);
        deletions.delete(workspace.getId(), developerAccountId);
        Instant through =
                conversationRepository.findById(main.getId()).orElseThrow().getClearedThrough();
        long epoch = conversationRepository
                .readScopeEpoch(workspace.getId(), developerAccountId)
                .orElseThrow();

        deletions.delete(workspace.getId(), developerAccountId);

        assertThat(journalFacts(workspace, developerAccountId)).isEqualTo(1);
        assertThat(conversationRepository.findById(main.getId()).orElseThrow().getClearedThrough())
                .isEqualTo(through);
        assertThat(conversationRepository
                        .readScopeEpoch(workspace.getId(), developerAccountId)
                        .orElseThrow())
                .isEqualTo(epoch);
    }

    @Test
    void shouldChangeNothingWhenTheDeveloperDeletesAConversationThatDoesNotExist() {
        long other = accountId(persistUser("delete-all-nobody"));

        deletions.delete(workspace.getId(), other);

        assertThat(conversationRepository.findMain(workspace.getId(), other)).isEmpty();
        assertThat(journalFacts(workspace, other)).isZero();
    }

    @Test
    void shouldHideTheMessagesThatAreOnlyPlaceholdersWhenTheDeveloperDeletesTheConversation() {
        ConversationTurnService.Submission asked = ask(workspace, main, "Never mind this");
        entries.deleteMessage(workspace.getId(), asked.question().getId());
        assertThat(entryRepository.hasShownInTree(workspace.getId(), main.getId()))
                .as("a deleted message shows as a placeholder")
                .isTrue();
        long epoch = scopeEpoch();

        deletions.delete(workspace.getId(), developerAccountId);

        assertThat(entryRepository.hasShownInTree(workspace.getId(), main.getId()))
                .isFalse();
        assertThat(journalFacts(workspace, developerAccountId)).isEqualTo(1);
        assertThat(scopeEpoch())
                .as("another open reader reads again, so the placeholder leaves it")
                .isGreaterThan(epoch);
    }

    @Test
    void shouldEraseOnlyTheListedEntriesWhenARestoreReplaysADeletionThatNamesThem() {
        Tree tree = history(workspace, main, false);
        Conversation colleaguesMain = conversations.findOrCreateMain(workspace.getId(), colleagueAccountId);
        // As a restore from before an account claim holds it: the delete erased it, another account holds it again.
        ConversationEntry claimedSince = entries.append(
                workspace.getId(), colleaguesMain.getId(), ConversationLedgerFixtures.hephaestus("Claimed since"));
        ConversationEntry theirs = entries.append(
                workspace.getId(), colleaguesMain.getId(), ConversationLedgerFixtures.hephaestus("Never mine"));
        ConversationEntry unlisted =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Not listed"));
        List<UUID> listed = new ArrayList<>(
                tree.entries().stream().map(ConversationEntry::getId).toList());
        listed.add(claimedSince.getId());
        // As in a restore: the delete lies in the past, and the replay erases now.
        Instant through = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);

        assertThat(restored.deleteAgain(workspace.getId(), developerAccountId, through, listed))
                .isTrue();

        assertThat(listed)
                .allSatisfy(id -> assertThat(
                                entryRepository.findById(id).orElseThrow().isRedacted())
                        .isTrue());
        assertThat(stored(unlisted).isRedacted()).isFalse();
        assertThat(stored(theirs).isRedacted()).isFalse();
        assertThat(conversationRepository.findById(main.getId()).orElseThrow().getClearedThrough())
                .isAfter(through);
        assertThat(entryRepository.findShownBefore(workspace.getId(), main.getId(), Long.MAX_VALUE, 50))
                .as("what the replay erased is hidden, not left as placeholders")
                .extracting(ConversationEntry::getId)
                .containsExactly(unlisted.getId());
        assertThat(restored.deleteAgain(workspace.getId(), developerAccountId, through, listed))
                .as("a second replay changes nothing")
                .isFalse();
    }

    @Test
    void shouldHideThePlaceholdersWhenARestoreLacksADeletionThatErasedNothingElse() {
        ConversationTurnService.Submission asked = ask(workspace, main, "Never mind this");
        entries.deleteMessage(workspace.getId(), asked.question().getId());
        Instant through = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);

        assertThat(restored.deleteAgain(workspace.getId(), developerAccountId, through, List.of()))
                .isTrue();

        assertThat(entryRepository.hasShownInTree(workspace.getId(), main.getId()))
                .isFalse();
        assertThat(restored.deleteAgain(workspace.getId(), developerAccountId, through, List.of()))
                .as("a second replay changes nothing")
                .isFalse();
    }

    @Test
    void shouldNameTheEntriesItErasedInTheJournal() {
        Tree tree = history(workspace, main, true);

        deletions.delete(workspace.getId(), developerAccountId);

        assertThat(jdbcTemplate.queryForList(
                        "SELECT jsonb_array_elements_text(refs->'entryIds') FROM privacy_journal"
                                + " WHERE kind = 'CONVERSATION_DELETED' AND refs->>'workspaceId' = ?",
                        String.class,
                        String.valueOf(workspace.getId())))
                .containsAll(tree.entries().stream()
                        .map(entry -> entry.getId().toString())
                        .toList());
    }

    @Test
    void shouldShowAQuestionAskedAfterTheDeletionWithItsAnswer() {
        history(workspace, main, false);
        deletions.delete(workspace.getId(), developerAccountId);

        ConversationTurnService.Submission asked = ask(workspace, main, "Asked after the delete");
        ConversationEntry answer = ended(
                workspace,
                claim(asked),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Answered after it"));

        assertThat(entryRepository.findShownBefore(workspace.getId(), main.getId(), Long.MAX_VALUE, 50))
                .extracting(ConversationEntry::getId)
                .containsExactlyInAnyOrder(asked.question().getId(), answer.getId());
        assertThat(stored(asked.question()).getText()).isEqualTo("Asked after the delete");
        assertThat(stored(answer).isRedacted()).isFalse();
    }

    @Test
    void shouldHideWhatItErasedAndShowWhatItDidNotWhicheverClockStampedIt() {
        Tree tree = history(workspace, main, false);
        // A replica whose clock leads stamped this one.
        stampedAt(tree.question(), Instant.now().plus(1, ChronoUnit.HOURS));
        jdbcTemplate.update(
                "UPDATE conversation SET created_at = ? WHERE parent_conversation_id = ?",
                Timestamp.from(Instant.now().plus(1, ChronoUnit.HOURS)),
                main.getId());

        deletions.delete(workspace.getId(), developerAccountId);

        assertThat(entryRepository.hasShownInTree(workspace.getId(), main.getId()))
                .isFalse();
        assertThat(entryRepository.findThreadSummariesOfMain(workspace.getId(), main.getId(), EVERY_SURFACE, true, 50))
                .isEmpty();
        // The leading clock does not reach the marker, so the journal never holds a time still to come.
        assertThat(journalThrough(workspace, developerAccountId)).isBeforeOrEqualTo(turnRepository.databaseClock());
        // And one whose clock trails stamped this one, after the delete.
        ConversationEntry later =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Written later"));
        stampedAt(later, Instant.now().minus(1, ChronoUnit.DAYS));
        assertThat(entryRepository.findShownBefore(workspace.getId(), main.getId(), Long.MAX_VALUE, 50))
                .extracting(ConversationEntry::getId)
                .containsExactly(later.getId());
        assertThat(timeline.entry(workspace.getId(), developerAccountId, later.getId())
                        .id())
                .isEqualTo(later.getId());
    }

    @Test
    void shouldReadNoSingleEntryOfADeletedConversation() {
        Tree tree = history(workspace, main, false);
        UUID erased = tree.entries().get(1).getId();

        deletions.delete(workspace.getId(), developerAccountId);

        assertThatThrownBy(() -> timeline.entry(workspace.getId(), developerAccountId, erased))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> timeline.requireOwnedEntry(workspace.getId(), developerAccountId, erased))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(timeline.liveEntry(workspace.getId(), developerAccountId, erased))
                .isEmpty();
    }

    /**
     * Retention can leave statistics that say no entry holds words and none is an answer (#5784). If PostgreSQL
     * last analyzed conversations before that workspace had one, it also expects the join on workspace and
     * conversation to match almost nothing. Scanning the batch once per matching entry then exceeds one second.
     */
    @Test
    void shouldEraseAConversationWithMoreEntriesThanAStatementTakesParameters() {
        // Two conversations make this workspace the only common value when PostgreSQL samples the table.
        conversations.findOrCreateMain(workspace.getId(), colleagueAccountId);
        schemaOwner.execute("ALTER TABLE conversation SET (autovacuum_enabled = false)");
        try {
            schemaOwner.execute("ANALYZE conversation");
            Conversation longConversation = conversations.findOrCreateMain(elsewhere.getId(), developerAccountId);
            eraseWithStaleConversationStatistics(longConversation);
            assertThat(unredactedIn(longConversation)).isZero();
            // Other tests read across the whole ledger.
            jdbcTemplate.update("DELETE FROM conversation_entry WHERE conversation_id = ?", longConversation.getId());
        } finally {
            schemaOwner.execute("ALTER TABLE conversation RESET (autovacuum_enabled)");
            schemaOwner.execute("ANALYZE conversation, conversation_entry");
        }
    }

    private void eraseWithStaleConversationStatistics(Conversation longConversation) {
        Conversation erased =
                conversations.findOrCreateMain(elsewhere.getId(), accountId(persistUser("delete-all-erased-owner")));
        jdbcTemplate.update("""
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                                created_at, redacted_at)
                SELECT gen_random_uuid(), ?, ?, ?, s, CASE WHEN s % 3 = 0 THEN 'TOOL_RESULT' ELSE 'USER' END, 'APP', '',
                       now(), now()
                FROM generate_series(1, 5000) s
                """, elsewhere.getId(), erased.getId(), erased.getAccountId());
        schemaOwner.execute("ALTER TABLE conversation_entry SET (autovacuum_enabled = false)");
        try {
            schemaOwner.execute("ANALYZE conversation_entry");
            jdbcTemplate.update("DELETE FROM conversation_entry WHERE conversation_id = ?", erased.getId());
            // PostgreSQL's protocol counts a statement's parameters in 16 bits.
            int count = 66_000;
            jdbcTemplate.update("""
                    INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface,
                                                    text, created_at)
                    SELECT gen_random_uuid(), ?, ?, ?, s, 'ANSWER', 'APP', 'filler', now()
                    FROM generate_series(1, ?) s
                    """, elsewhere.getId(), longConversation.getId(), developerAccountId, count);

            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbcTemplate.execute("SET LOCAL plan_cache_mode = force_custom_plan");
                jdbcTemplate.execute("SET LOCAL statement_timeout = '1s'");
                deletions.delete(elsewhere.getId(), developerAccountId);
            });
        } finally {
            schemaOwner.execute("ALTER TABLE conversation_entry RESET (autovacuum_enabled)");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseAThreadEntryThatIsStillBeingAppendedWhenTheDeveloperDeletesTheConversation(boolean once)
            throws Exception {
        Tree tree = history(workspace, main, false);
        ConversationEntryDraft plain = ConversationLedgerFixtures.hephaestus("Appended meanwhile");
        ConversationEntryDraft draft = new ConversationEntryDraft(
                plain.kind(),
                plain.surface(),
                plain.text(),
                plain.payload(),
                null,
                UUID.randomUUID().toString(),
                null);
        List<ConversationEntry> appended = new ArrayList<>();
        var appending = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbcTemplate,
                () -> appended.add(
                        once
                                ? entries.appendOnce(
                                                workspace.getId(), tree.thread().getId(), draft)
                                        .entry()
                                : entries.append(
                                        workspace.getId(), tree.thread().getId(), draft)));

        var deleting = CompletableFuture.runAsync(() -> deletions.delete(workspace.getId(), developerAccountId));
        appending.commitAfter(deleting, () -> assertThat(deleting.isDone()).isFalse());
        deleting.get(20, TimeUnit.SECONDS);

        assertThat(stored(appended.getFirst()).isRedacted()).isTrue();
    }

    @Test
    void shouldLetATurnThatStoresItsAnswerFinishAndEraseTheAnswer() throws Exception {
        ConversationTurnService.Submission asked = ask(workspace, main, "Answered while deleting");
        ConversationTurn running = claim(asked);
        List<ConversationEntry> answers = new ArrayList<>();
        var ending = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbcTemplate,
                () -> turns.held(
                        workspace.getId(),
                        running.getId(),
                        running.getAttempt(),
                        Objects.requireNonNull(running.getRunId())),
                () -> answers.add(ended(
                        workspace,
                        running,
                        ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Stored meanwhile"))));

        var deleting = CompletableFuture.runAsync(() -> deletions.delete(workspace.getId(), developerAccountId));
        ending.commitAfter(deleting, () -> assertThat(deleting.isDone()).isFalse());
        deleting.get(20, TimeUnit.SECONDS);

        assertThat(stored(answers.getFirst()).isRedacted()).isTrue();
        assertThat(stored(asked.question()).isRedacted()).isTrue();
    }

    @Test
    void shouldLetASlackContentRemovalFinishWhenTheDeveloperDeletesTheConversationMeanwhile() throws Exception {
        ConversationTurnService.Submission asked = turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK,
                        "Asked in Slack",
                        UUID.randomUUID().toString(),
                        "18.01",
                        null));
        ConversationTurn running = claim(asked);
        // The removal stops the Slack turns, which locks each, and then redacts under the conversation's row.
        var removing = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbcTemplate,
                () -> {
                    var _ = turnRepository.lockById(running.getId()).orElseThrow();
                },
                () -> entries.redactSlackEntries(workspace.getId()));

        var deleting = CompletableFuture.runAsync(() -> deletions.delete(workspace.getId(), developerAccountId));
        removing.commitAfter(deleting, () -> assertThat(deleting.isDone()).isFalse());
        deleting.get(20, TimeUnit.SECONDS);

        assertThat(stored(asked.question()).isRedacted()).isTrue();
    }

    private void stampedAt(ConversationEntry entry, Instant at) {
        jdbcTemplate.update(
                "UPDATE conversation_entry SET created_at = ? WHERE id = ?", Timestamp.from(at), entry.getId());
    }

    private long scopeEpoch() {
        return conversationRepository
                .readScopeEpoch(workspace.getId(), developerAccountId)
                .orElse(0L);
    }

    @Test
    void shouldEraseAgainAndSetTheMarkerAgainWhenARestoreReplaysTheDeletion() {
        Tree tree = history(workspace, main, true);
        Instant through = Instant.now().plus(1, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MICROS);

        assertThat(restored.deleteAgain(workspace.getId(), developerAccountId, through, null))
                .isTrue();

        assertThat(tree.entries())
                .allSatisfy(entry -> assertThat(stored(entry).isRedacted())
                        .as(entry.getKind().name())
                        .isTrue());
        assertThat(turnRepository.findById(tree.queued().getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.STOPPED);
        assertThat(conversationRepository.findById(main.getId()).orElseThrow().getClearedThrough())
                .isEqualTo(through);
        assertThat(entryRepository.hasShownInTree(workspace.getId(), main.getId()))
                .isFalse();
        assertThat(restored.deleteAgain(workspace.getId(), developerAccountId, through, null))
                .as("a second replay changes nothing")
                .isFalse();
    }

    @Test
    void shouldKeepAnEntryCreatedAfterTheDeletionWhenARestoreReplaysIt() {
        Tree tree = history(workspace, main, false);
        Instant through = Instant.now().plus(1, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MICROS);
        ConversationEntry later =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Written later"));
        jdbcTemplate.update(
                "UPDATE conversation_entry SET created_at = ? WHERE id = ?",
                Timestamp.from(through.plus(1, ChronoUnit.HOURS)),
                later.getId());

        restored.deleteAgain(workspace.getId(), developerAccountId, through, null);

        assertThat(stored(later).isRedacted()).isFalse();
        assertThat(stored(later).getText()).isEqualTo("Written later");
        assertThat(tree.entries())
                .allSatisfy(entry -> assertThat(stored(entry).isRedacted())
                        .as(entry.getKind().name())
                        .isTrue());
        assertThat(entryRepository.findShownBefore(workspace.getId(), main.getId(), Long.MAX_VALUE, 50))
                .extracting(ConversationEntry::getId)
                .containsExactly(later.getId());
    }

    @Test
    void shouldKeepThePlaceholderOfAMessageDeletedAfterTheConversationWasDeleted() {
        history(workspace, main, false);
        deletions.delete(workspace.getId(), developerAccountId);
        ConversationTurnService.Submission asked = ask(workspace, main, "Asked after the delete");
        assertThat(entryRepository.findShownBefore(workspace.getId(), main.getId(), Long.MAX_VALUE, 50))
                .extracting(ConversationEntry::getId)
                .containsExactly(asked.question().getId());

        entries.deleteMessage(workspace.getId(), asked.question().getId());

        assertThat(stored(asked.question()).isRedacted()).isTrue();
        assertThat(entryRepository.findShownBefore(workspace.getId(), main.getId(), Long.MAX_VALUE, 50))
                .extracting(ConversationEntry::getId)
                .containsExactly(asked.question().getId());
    }

    private ConversationEntry stored(ConversationEntry entry) {
        return entryRepository.findById(entry.getId()).orElseThrow();
    }

    private JsonNode payload(ConversationEntry entry) {
        return Objects.requireNonNull(stored(entry).getPayload());
    }

    private long unredactedIn(Conversation... tree) {
        long count = 0;
        for (Conversation conversation : tree) {
            count += Objects.requireNonNull(jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM conversation_entry WHERE conversation_id = ? AND redacted_at IS NULL",
                    Long.class,
                    conversation.getId()));
        }
        return count;
    }

    private long journalFacts(Workspace in, long accountId) {
        return Objects.requireNonNull(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'CONVERSATION_DELETED'"
                        + " AND refs->>'workspaceId' = ? AND refs->>'accountId' = ?",
                Long.class,
                String.valueOf(in.getId()),
                String.valueOf(accountId)));
    }

    private Instant journalThrough(Workspace in, long accountId) {
        return Instant.parse(Objects.requireNonNull(jdbcTemplate.queryForObject(
                "SELECT refs->>'through' FROM privacy_journal WHERE kind = 'CONVERSATION_DELETED'"
                        + " AND refs->>'workspaceId' = ? AND refs->>'accountId' = ?",
                String.class,
                String.valueOf(in.getId()),
                String.valueOf(accountId))));
    }

    @Test
    void shouldEraseAThreadQuestionThatIsStillBeingWrittenWhenTheDeveloperDeletesTheConversation() throws Exception {
        Tree tree = history(workspace, main, false);
        List<ConversationTurnService.Submission> late = new ArrayList<>();
        var writing = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbcTemplate,
                () -> late.add(ask(workspace, tree.thread(), "Still on its way")));

        var deleting = CompletableFuture.runAsync(() -> deletions.delete(workspace.getId(), developerAccountId));
        writing.commitAfter(deleting, () -> assertThat(deleting.isDone()).isFalse());
        deleting.get(20, TimeUnit.SECONDS);

        assertThat(stored(late.getFirst().question()).isRedacted()).isTrue();
        assertThat(turnRepository
                        .findById(late.getFirst().turn().getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ConversationTurn.Status.STOPPED);
    }

    private ConversationTurnService.Submission ask(Workspace in, Conversation conversation, String text) {
        return turns.submit(
                in.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, UUID.randomUUID().toString(), null, null));
    }

    private ConversationTurn claim(ConversationTurnService.Submission submission) {
        ConversationTurn claimed = claims.claimNext().orElseThrow();
        assertThat(claimed.getId()).isEqualTo(submission.turn().getId());
        return claimed;
    }

    /** Ends the turn with the Pi entry its host appended, and returns the stored entry. */
    private ConversationEntry ended(Workspace in, ConversationTurn turn, JsonNode piEntry) {
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, List.of(piEntry), null, null));
        return ConversationLedgerFixtures.turnEntries(entityManager, in.getId(), turn.getId())
                .getLast();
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
