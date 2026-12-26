package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDeletions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDraft;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLeaseLostException;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationPartialUpdates;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Absorbing an unclaimed account moves its Hephaestus conversations to the claiming account. Where both have a main
 * conversation in a workspace, the absorbed one merges into the claiming one ({@link ConversationAccountAbsorptionContributor}).
 */
@Transactional
class ConversationAccountAbsorptionIntegrationTest extends BaseIntegrationTest {

    /** Every surface, as the app reads the thread list. */
    private static final List<String> EVERY_SURFACE =
            Stream.of(ConversationEntry.Surface.values()).map(Enum::name).toList();

    @BeforeEach
    void clearOtherTestsRuns() {
        // Turn capacity is global, including committed runs from other test classes.
        databaseTestUtils.cleanDatabase();
    }

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService entries;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager entityManager;

    private Workspace workspace(String name) {
        return workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    private long claimedAccount(String name) {
        return account(name, Account.Status.ACTIVE, IdentityProviderType.GITHUB, "https://github.com", "");
    }

    private long unclaimedSlackAccount() {
        return account(
                "Slack developer", Account.Status.UNCLAIMED, IdentityProviderType.SLACK, "https://slack.com", "T1");
    }

    private long account(String name, Account.Status status, IdentityProviderType type, String serverUrl, String team) {
        var account = AccountFixtures.withStatus(name, status);
        account = accounts.save(account);
        var provider = providers
                .findByTypeAndServerUrl(type, serverUrl)
                .orElseGet(() -> providers.save(new IdentityProvider(type, serverUrl)));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("U" + UUID.randomUUID().toString().substring(0, 8));
        identity.setProviderTeamId(team);
        identities.save(identity);
        return Objects.requireNonNull(account.getId());
    }

    private PersonIdentity identityOf(long accountId) {
        var identity = identities.findActiveByAccountId(accountId).getFirst();
        return PersonIdentity.of(identity.getProviderId(), identity.getProviderUserKey(), identity.getProviderTeamId());
    }

    @Autowired
    private ConversationDeletions deletions;

    @Autowired
    private ConversationRedaction redaction;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private RestoredConversationDeletions restored;

    @Autowired
    private ConversationTimeline timeline;

    @Test
    void shouldShowWhatAnAbsorbedAccountBringsIntoADeletedConversationAndKeepItThroughAReplay() {
        Workspace shared = workspace("absorb-after-delete");
        long claimed = claimedAccount("Claimed developer");
        long unclaimed = unclaimedSlackAccount();
        Conversation kept = conversations.findOrCreateMain(shared.getId(), claimed);
        UUID deleted = hephaestus(shared, kept, "Deleted before the claim").getId();
        Conversation absorbed = conversations.findOrCreateMain(shared.getId(), unclaimed);
        // The developer's own messages: only those can be deleted, and the app shows no erased message of Hephaestus.
        UUID older = question(shared, absorbed, "Older than the delete").getId();
        UUID erasedParent =
                question(shared, absorbed, "Erased, with a reply below").getId();
        Conversation thread = conversations.openThread(shared.getId(), erasedParent);
        UUID reply = hephaestus(shared, thread, "A reply that keeps its words").getId();
        redaction.redact(List.of(erasedParent));
        entityManager.flush();
        assertThat(jdbc.update(
                        "UPDATE conversation_entry SET created_at = created_at - INTERVAL '1 day' WHERE account_id = ?",
                        unclaimed))
                .isEqualTo(3);
        deletions.delete(shared.getId(), claimed);
        entityManager.flush();

        people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, identityOf(unclaimed)));
        entityManager.flush();
        entityManager.clear();

        // The erased parent stays in place, as the only way to the reply below it.
        assertThat(entryRepository.findShownBefore(shared.getId(), kept.getId(), Long.MAX_VALUE, 50))
                .extracting(ConversationEntry::getId)
                .containsExactlyInAnyOrder(older, erasedParent);
        assertThat(entryRepository.findShownBefore(shared.getId(), thread.getId(), Long.MAX_VALUE, 50))
                .extracting(ConversationEntry::getId)
                .containsExactly(reply);
        assertThat(entryRepository.findThreadSummariesOfMain(shared.getId(), kept.getId(), EVERY_SURFACE, true, 50))
                .hasSize(1);

        var fact = jdbc.queryForMap(
                "SELECT refs->>'through' AS through, refs->'entryIds' #>> '{0}' AS erased,"
                        + " jsonb_array_length(refs->'entryIds') AS count FROM privacy_journal"
                        + " WHERE kind = 'CONVERSATION_DELETED' AND refs->>'accountId' = ?",
                String.valueOf(claimed));
        assertThat(fact).containsEntry("erased", deleted.toString()).containsEntry("count", 1);
        restored.deleteAgain(
                shared.getId(),
                claimed,
                Instant.parse(Objects.requireNonNull((String) fact.get("through"))),
                List.of(deleted));
        entityManager.flush();

        assertThat(rows(kept.getId()))
                .filteredOn(Row::redacted)
                .extracting(Row::id)
                .containsExactly(deleted, erasedParent);
        assertThat(rows(thread.getId())).filteredOn(Row::redacted).isEmpty();

        // Older than the delete, and erased after it: it stays as a placeholder, and can be asked for again.
        entries.deleteMessage(shared.getId(), older);
        entityManager.flush();
        entityManager.clear();

        timeline.requireOwnedEntry(shared.getId(), claimed, older);
        assertThat(entryRepository.findShownBefore(shared.getId(), kept.getId(), Long.MAX_VALUE, 50))
                .extracting(ConversationEntry::getId)
                .containsExactlyInAnyOrder(older, erasedParent);
    }

    @Test
    void shouldRefuseToMoveASlackConversationWithoutItsOwnersVerifiedIdentity() {
        var workspace = workspace("absorb-wrong-identity");
        long claimed = claimedAccount("Claimed developer");
        long unclaimed = unclaimedSlackAccount();
        long otherSlackAccount = unclaimedSlackAccount();
        var conversation = conversations.findOrCreateMain(workspace.getId(), unclaimed);
        entityManager.flush();
        assertThat(jdbc.update("""
                UPDATE conversation SET slack_team_id = 'T1', slack_user_id = ?, slack_channel_id = 'D1'
                WHERE id = ?
                """, identityOf(unclaimed).subject(), conversation.getId()))
                .isOne();

        assertThatThrownBy(
                        () -> people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, identityOf(otherSlackAccount))))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        assertThat(jdbc.queryForMap(
                        "SELECT account_id, slack_channel_id FROM conversation WHERE id = ?", conversation.getId()))
                .containsEntry("account_id", unclaimed)
                .containsEntry("slack_channel_id", "D1");
    }

    private ConversationEntry question(Workspace workspace, Conversation conversation, String text) {
        return entries.append(
                workspace.getId(),
                conversation.getId(),
                new ConversationEntryDraft(
                        ConversationEntry.Kind.USER, ConversationEntry.Surface.SLACK, text, null, null, null, null));
    }

    private ConversationEntry hephaestus(Workspace workspace, Conversation conversation, String text) {
        return entries.append(workspace.getId(), conversation.getId(), ConversationLedgerFixtures.hephaestus(text));
    }

    /** The conversation's entries in order: their ids, and whether a redaction erased them. */
    private record Row(UUID id, long seq, boolean redacted) {}

    private List<Row> rows(UUID conversationId) {
        return jdbc.query(
                "SELECT id, seq, redacted_at IS NOT NULL FROM conversation_entry WHERE conversation_id = ? ORDER BY seq",
                (rs, row) ->
                        new Row(Objects.requireNonNull(rs.getObject(1, UUID.class)), rs.getLong(2), rs.getBoolean(3)),
                conversationId);
    }

    @Test
    void shouldMergeTheAbsorbedMainAfterTheClaimingMainAndMoveEveryOtherConversation() {
        Workspace shared = workspace("absorb-shared");
        Workspace onlyAbsorbed = workspace("absorb-only");
        long claimed = claimedAccount("Claimed developer");
        long unclaimed = unclaimedSlackAccount();

        Conversation kept = conversations.findOrCreateMain(shared.getId(), claimed);
        UUID keptFirst = hephaestus(shared, kept, "Kept one").getId();
        UUID keptSecond = hephaestus(shared, kept, "Kept two").getId();
        Conversation absorbed = conversations.findOrCreateMain(shared.getId(), unclaimed);
        ConversationEntry absorbedFirst = hephaestus(shared, absorbed, "Absorbed one");
        UUID summary = entries.append(
                        shared.getId(),
                        absorbed.getId(),
                        new ConversationEntryDraft(
                                ConversationEntry.Kind.SUMMARY,
                                ConversationEntry.Surface.SYSTEM,
                                "What was said before.",
                                ConversationLedgerFixtures.compaction(
                                        ConversationLedgerFixtures.piId(), "What was said.", "x"),
                                null,
                                null,
                                null))
                .getId();
        UUID absorbedLast = hephaestus(shared, absorbed, "Absorbed two").getId();
        Conversation thread = conversations.openThread(shared.getId(), absorbedFirst.getId());
        UUID inThread = hephaestus(shared, thread, "In the thread").getId();
        member(shared, unclaimed);
        ConversationTurnService.Submission asked = turns.submit(
                shared.getId(),
                absorbed.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "Still there?",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        Conversation elsewhere = conversations.findOrCreateMain(onlyAbsorbed.getId(), unclaimed);

        people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, identityOf(unclaimed)));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversation WHERE id = ?", Long.class, absorbed.getId()))
                .as("the absorbed main is gone")
                .isZero();
        assertThat(rows(kept.getId()))
                .as("the absorbed entries follow the kept ones in their own order, under the same ids")
                .extracting(Row::id)
                .containsExactly(
                        keptFirst,
                        keptSecond,
                        absorbedFirst.getId(),
                        summary,
                        absorbedLast,
                        asked.question().getId());
        assertThat(rows(kept.getId())).extracting(Row::seq).isSorted().doesNotHaveDuplicates();
        assertThat(rows(kept.getId()))
                .as("only the absorbed summary is erased, so the next turn summarizes the merged conversation")
                .filteredOn(Row::redacted)
                .extracting(Row::id)
                .containsExactly(summary);
        assertThat(jdbc.queryForMap(
                        "SELECT parent_conversation_id, parent_entry_id, account_id FROM conversation WHERE id = ?",
                        thread.getId()))
                .as("the thread follows its parent message")
                .containsEntry("parent_conversation_id", kept.getId())
                .containsEntry("parent_entry_id", absorbedFirst.getId())
                .containsEntry("account_id", claimed);
        assertThat(jdbc.queryForObject(
                        "SELECT conversation_id FROM conversation_turn WHERE id = ?",
                        UUID.class,
                        asked.turn().getId()))
                .isEqualTo(kept.getId());
        assertThat(jdbc.queryForObject(
                        "SELECT r.concurrency_key FROM conversation_turn t JOIN agent_run r ON r.id = t.run_id WHERE t.id = ?",
                        String.class,
                        asked.turn().getId()))
                .as("its queued run waits behind the kept conversation's turns")
                .isEqualTo("conversation:" + kept.getId());
        assertThat(jdbc.queryForObject(
                        "SELECT account_id FROM conversation WHERE id = ?", Long.class, elsewhere.getId()))
                .as("a main without a clash moves")
                .isEqualTo(claimed);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversation WHERE account_id = ?", Long.class, unclaimed))
                .isZero();
        assertThat(jdbc.queryForList(
                        "SELECT account_id FROM conversation_entry WHERE id IN (?, ?, ?, ?, ?)",
                        Long.class,
                        absorbedFirst.getId(),
                        summary,
                        absorbedLast,
                        asked.question().getId(),
                        inThread))
                .as("each merged entry and the thread's entry stay, under the claiming account")
                .hasSize(5)
                .containsOnly(claimed);
        assertThat(jdbc.queryForObject(
                        "SELECT account_id FROM conversation_turn WHERE id = ?",
                        Long.class,
                        asked.turn().getId()))
                .as("the moved turn carries the claiming account")
                .isEqualTo(claimed);
    }

    @Test
    void shouldQueueTheAbsorbedRunningTurnAgainAndRefuseItsHostWhenBothMainsRunATurn() {
        Workspace shared = workspace("absorb-running");
        long claimed = claimedAccount("Claimed developer");
        long unclaimed = unclaimedSlackAccount();
        Conversation kept = conversations.findOrCreateMain(shared.getId(), claimed);
        Conversation absorbed = conversations.findOrCreateMain(shared.getId(), unclaimed);
        ConversationTurnService.Submission inApp =
                ask(shared, kept, ConversationTurn.Surface.APP, "Asked in the app", null);
        ConversationTurnService.Submission inSlack =
                ask(shared, absorbed, ConversationTurn.Surface.SLACK, "Asked in a Slack DM", "17.01");
        ConversationTurn appAttempt = start(inApp.turn().getId());
        UUID slackTurn = inSlack.turn().getId();
        ConversationTurn slackClaim = start(slackTurn);
        int slackAttempt = slackClaim.getAttempt();
        UUID slackLease = Objects.requireNonNull(slackClaim.getRunId());
        turnRepository.flush();

        people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, identityOf(unclaimed)));

        assertThat(jdbc.queryForList(
                        "SELECT id FROM conversation_turn WHERE conversation_id = ? AND status = 'RUNNING'",
                        UUID.class,
                        kept.getId()))
                .as("the merged conversation runs one turn")
                .containsExactly(appAttempt.getId());
        assertThat(jdbc.queryForMap("SELECT status, conversation_id FROM conversation_turn WHERE id = ?", slackTurn))
                .as("the absorbed turn waits for its next attempt in the merged conversation")
                .containsEntry("status", "QUEUED")
                .containsEntry("conversation_id", kept.getId());
        assertThat(jdbc.queryForMap(
                        "SELECT conversation_id, redacted_at IS NULL AS kept FROM conversation_entry WHERE id = ?",
                        inSlack.question().getId()))
                .as("the question stays")
                .containsEntry("conversation_id", kept.getId())
                .containsEntry("kept", true);
        assertThatThrownBy(() -> turns.updatePartial(
                        shared.getId(),
                        slackTurn,
                        slackAttempt,
                        slackLease,
                        ConversationPartialUpdates.whole(JsonNodeFactory.instance.objectNode())))
                .as("the host of the absorbed attempt lost its lease")
                .isInstanceOf(ConversationLeaseLostException.class);
        assertThatThrownBy(() -> turns.end(
                        shared.getId(),
                        slackTurn,
                        slackAttempt,
                        slackLease,
                        new ConversationTurnService.Ending(
                                ConversationTurn.Status.DONE,
                                List.of(ConversationLedgerFixtures.answer(
                                        ConversationLedgerFixtures.piId(), "A stale answer")),
                                null,
                                null)))
                .isInstanceOf(ConversationLeaseLostException.class);
        assertThat(events.stream(
                        ConversationLedgerEvents.AttemptTakenBack.class,
                        ConversationLedgerEvents.AttemptTakenBack::turnId,
                        slackTurn))
                .as("the absorbed attempt is billed and its feedback claims settled after the merge commits")
                .singleElement()
                .satisfies(taken -> {
                    assertThat(taken.turnId()).isEqualTo(slackTurn);
                    assertThat(taken.attempt()).isEqualTo(slackAttempt);
                });
    }

    /** Each turn that is taken back locks the budgets of its workspace, so two absorptions need the same order. */
    @Test
    void shouldTakeRunningTurnsBackInWorkspaceOrderWhateverTheConversationIds() {
        long claimed = claimedAccount("Claimed developer");
        long unclaimed = unclaimedSlackAccount();
        Workspace first;
        Workspace second;
        Conversation inFirst;
        Conversation inSecond;
        do {
            first = workspace("absorb-first");
            second = workspace("absorb-second");
            inSecond = conversations.findOrCreateMain(second.getId(), unclaimed);
            inFirst = conversations.findOrCreateMain(first.getId(), unclaimed);
        } while (inSecond.getId().toString().compareTo(inFirst.getId().toString()) > 0);
        conversations.findOrCreateMain(first.getId(), claimed);
        conversations.findOrCreateMain(second.getId(), claimed);
        UUID firstTurn = ask(first, inFirst, ConversationTurn.Surface.SLACK, "Asked in one team", "17.01")
                .turn()
                .getId();
        start(firstTurn);
        UUID secondTurn = ask(second, inSecond, ConversationTurn.Surface.SLACK, "Asked in another team", "17.02")
                .turn()
                .getId();
        start(secondTurn);
        turnRepository.flush();

        people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, identityOf(unclaimed)));

        var running = List.of(firstTurn, secondTurn);
        assertThat(events.stream(
                        ConversationLedgerEvents.AttemptTakenBack.class,
                        taken -> running.contains(taken.turnId()),
                        true))
                .extracting(ConversationLedgerEvents.AttemptTakenBack::turnId)
                .containsExactly(firstTurn, secondTurn);
    }

    @Test
    void shouldStartMergedQuestionsInLedgerOrderRatherThanTheirOriginalRunOrder() {
        Workspace shared = workspace("absorb-order");
        long claimed = claimedAccount("Claimed developer");
        long unclaimed = unclaimedSlackAccount();
        Conversation kept = conversations.findOrCreateMain(shared.getId(), claimed);
        Conversation absorbed = conversations.findOrCreateMain(shared.getId(), unclaimed);
        var firstSubmitted = ask(shared, absorbed, ConversationTurn.Surface.SLACK, "Asked first", "17.01");
        var keptQuestion = ask(shared, kept, ConversationTurn.Surface.APP, "Kept first in the merged ledger", null);
        turnRepository.flush();

        people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, identityOf(unclaimed)));

        ConversationTurn next = claims.claim(keptQuestion.turn());
        assertThat(next.getId()).isEqualTo(keptQuestion.turn().getId());
        turns.end(
                shared.getId(),
                next.getId(),
                next.getAttempt(),
                next.getRunId(),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, List.of(), null, null));
        assertThat(claims.claim(keptQuestion.turn()).getId())
                .isEqualTo(firstSubmitted.turn().getId());
    }

    @Test
    void shouldFenceAStoppedHolderBeforeMovingItsConversation() {
        Workspace shared = workspace("absorb-stopped");
        long claimed = claimedAccount("Claimed developer");
        long unclaimed = unclaimedSlackAccount();
        Conversation kept = conversations.findOrCreateMain(shared.getId(), claimed);
        Conversation absorbed = conversations.findOrCreateMain(shared.getId(), unclaimed);
        var stoppedQuestion = ask(shared, absorbed, ConversationTurn.Surface.SLACK, "Stop this answer", "17.01");
        ConversationTurn holder = claims.claim(stoppedQuestion.turn());
        UUID run = holder.getRunId();
        int epoch = holder.getAttempt();
        turns.stop(shared.getId(), holder.getId());
        var keptQuestion = ask(shared, kept, ConversationTurn.Surface.APP, "Next answer", null);
        turnRepository.flush();

        people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, identityOf(unclaimed)));

        assertThat(claims.claim(keptQuestion.turn()).getId())
                .isEqualTo(keptQuestion.turn().getId());
        assertThatThrownBy(() -> turns.updatePartial(
                        shared.getId(),
                        holder.getId(),
                        epoch,
                        run,
                        ConversationPartialUpdates.whole(JsonNodeFactory.instance.objectNode())))
                .isInstanceOf(ConversationLeaseLostException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM conversation_turn WHERE id = ?", String.class, holder.getId()))
                .isEqualTo("STOPPED");
    }

    @Test
    void shouldPurgeTurnsBeforeTheirRunsAndKeepAnotherWorkspacesConversation() {
        Workspace purged = workspace("purge-turn");
        Workspace kept = workspace("keep-turn");
        long developer = claimedAccount("Developer");
        var purgedConversation = conversations.findOrCreateMain(purged.getId(), developer);
        var keptConversation = conversations.findOrCreateMain(kept.getId(), developer);
        var deletedTurn = ask(purged, purgedConversation, ConversationTurn.Surface.APP, "Remove this", null)
                .turn();
        var keptTurn = ask(kept, keptConversation, ConversationTurn.Surface.APP, "Keep this", null)
                .turn();
        turns.stop(purged.getId(), deletedTurn.getId());
        UUID deletedRun = deletedTurn.getRunId();
        turnRepository.flush();

        lifecycle.purgeWorkspace(purged.getWorkspaceSlug());

        assertThat(jdbc.queryForList("SELECT id FROM conversation_turn WHERE id = ?", UUID.class, deletedTurn.getId()))
                .isEmpty();
        assertThat(jdbc.queryForList("SELECT id FROM agent_run WHERE id = ?", UUID.class, deletedRun))
                .isEmpty();
        assertThat(jdbc.queryForList("SELECT id FROM conversation_turn WHERE id = ?", UUID.class, keptTurn.getId()))
                .containsExactly(keptTurn.getId());
        assertThat(jdbc.queryForList("SELECT id FROM agent_run WHERE id = ?", UUID.class, keptTurn.getRunId()))
                .containsExactly(keptTurn.getRunId());
    }

    private ConversationTurnService.Submission ask(
            Workspace workspace,
            Conversation conversation,
            ConversationTurn.Surface surface,
            String text,
            @Nullable String slackTs) {
        member(workspace, conversation.getAccountId());
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        surface, text, UUID.randomUUID().toString(), slackTs, null));
    }

    /** Only a member asks Hephaestus in a workspace. */
    private void member(Workspace workspace, long accountId) {
        jdbc.update(
                "INSERT INTO membership(workspace_id, account_id, role) VALUES (?, ?, 'MEMBER') ON CONFLICT DO NOTHING",
                workspace.getId(),
                accountId);
    }

    /** Claims turns until this one starts. A turn of another test that starts first rolls back with this test. */
    private ConversationTurn start(UUID turnId) {
        while (true) {
            ConversationTurn claimed = claims.claimNext().orElseThrow();
            if (claimed.getId().equals(turnId)) {
                return claimed;
            }
        }
    }
}
