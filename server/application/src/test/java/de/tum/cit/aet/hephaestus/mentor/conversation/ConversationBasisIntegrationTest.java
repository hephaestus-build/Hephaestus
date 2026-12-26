package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The basis of a turn's attempt ({@link ConversationBasis}): what the server binds before it releases words, and what a
 * removal then reaches. Each test is one assertion of the A0 prototype that belongs to the durable basis.
 */
class ConversationBasisIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(ConversationBasisIntegrationTest.class);

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService entries;

    @Autowired
    private ConversationSearch searches;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnCompletion completion;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private ConversationRedaction redaction;

    @Autowired
    private ConversationSituation situations;

    @Autowired
    private ConversationBasis basis;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SlackDataEraser slackContent;

    @Autowired
    private SlackChannelErasure slackChannels;

    @Autowired
    private SlackChannelConsentService slackConsent;

    @Autowired
    private SlackMonitoredChannelRepository slackMonitoredChannels;

    private Workspace workspace;
    private Conversation main;
    private long developer;
    private String marker;

    @BeforeEach
    void setUpLedger() {
        User owner = persistUser("basis-developer");
        workspace = createWorkspace("basis", "Hephaestus", "basis-org", AccountType.ORG, owner);
        developer = accountId(owner);
        main = conversations.findOrCreateMain(workspace.getId(), developer);
        // A random marker, so that no earlier test's rows can match it.
        marker = "zebra" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    /** A0 1: the server binds the path and the question to the attempt before the context leaves. */
    @Test
    void shouldBindThePathAndTheQuestionToTheAttemptBeforeTheContextLeaves() {
        Answered first = answer(main, "Which base image?", "Pin the image by digest.");

        ConversationTurn next = claim(ask(main, "And in CI?"));
        ConversationContextPathBuilder.TurnContext context = context(next);

        assertThat(context.entries()).hasSize(2);
        assertThat(sources(next))
                .containsExactlyInAnyOrder(first.question(), first.answer(), context.questionEntryId());
        assertThat(revisions(next)).containsOnly(0);
    }

    /** A0 2: each {@code search_conversation} hit is bound to the attempt before the hits leave. */
    @Test
    void shouldBindEachSearchHitToTheAttemptBeforeTheHitsLeave() {
        Answered opening = answer(main, "Hello", "Hello, how can I help?");
        Conversation thread = conversations.openThread(workspace.getId(), opening.answer());
        Answered sibling =
                answer(thread, "We rebase " + marker + " weekly", "Weekly rebases keep " + marker + " small.");
        ConversationTurn searching = claim(ask(main, "What did we decide?"));
        context(searching);
        Set<UUID> before = sources(searching);

        List<ConversationSearch.SearchHit> hits = search(searching, marker);

        assertThat(hits)
                .extracting(ConversationSearch.SearchHit::entryId)
                .containsExactlyInAnyOrder(sibling.question(), sibling.answer());
        Set<UUID> bound = new HashSet<>(sources(searching));
        bound.removeAll(before);
        assertThat(bound).containsExactlyInAnyOrder(sibling.question(), sibling.answer());
    }

    /** #7710: a message that a search returned only as a neighbour of its hit is a source like the hit itself. */
    @Test
    void shouldEraseAnAnswerWhenTheDeveloperDeletesAMessageThatTheSearchReadBesideItsHit() {
        Answered opening = answer(main, "Hello", "How can I help?");
        Answered asked = answer(main, "What does " + marker + " do?", "It steps over a row. Why is that fine?");
        Answered concluded = answer(main, "Because the mails stand alone.", "Right.");
        ConversationTurn searching =
                claim(ask(conversations.openThread(workspace.getId(), opening.answer()), "Can I use it here too?"));
        String prompt = context(searching).prompt();
        assertThat(sources(searching)).doesNotContain(concluded.question());

        assertThat(search(searching, marker))
                .extracting(ConversationSearch.SearchHit::entryId)
                .contains(asked.question(), concluded.question());
        assertThat(sources(searching)).contains(concluded.question());
        UUID derived = end(searching, prompt, "No. You said that the mails stand alone.");

        entries.deleteMessage(workspace.getId(), concluded.question());

        assertThat(redacted(derived)).containsExactly(true);
    }

    /**
     * #5256 and A0 13: a developer's delete erases every entry derived from the message, through history, through a
     * search hit and through an earlier derived answer, and nothing else. The next attempt's context and search hold
     * none of its words.
     */
    @Test
    void shouldEraseEveryEntryDerivedFromAMessageWhenTheDeveloperDeletesIt() {
        Answered opening = answer(main, "Hello", "Hello, how can I help?");
        Conversation searchingThread = conversations.openThread(workspace.getId(), opening.answer());
        Conversation quietThread = conversations.openThread(workspace.getId(), opening.question());
        Answered taken = answer(main, "My token is " + marker, "Noted the token " + marker + ".");
        Answered repeated = answer(main, "What next?", "Rotate " + marker + " soon.");
        ConversationTurn searching = claim(ask(searchingThread, "Find the token"));
        String prompt = context(searching).prompt();
        assertThat(search(searching, marker)).isNotEmpty();
        UUID found = end(searching, prompt, "It was " + marker + ".");
        Answered quiet = answer(quietThread, "Something else", "Nothing about tokens.");
        User other = persistUser("basis-other-developer");
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        Conversation othersMain = conversations.findOrCreateMain(workspace.getId(), accountId(other));
        Answered others = answer(othersMain, "My token is " + marker, "Noted the token " + marker + ".");

        entries.deleteMessage(workspace.getId(), taken.question());

        assertThat(redacted(taken.answer(), repeated.answer(), found)).containsOnly(true);
        assertThat(redacted(opening.question(), opening.answer(), repeated.question(), quiet.answer()))
                .containsOnly(false);
        assertThat(redacted(others.question(), others.answer())).containsOnly(false);
        ConversationTurn next = claim(ask(main, "Where were we?"));
        assertThat(context(next).entries().toString()).doesNotContain(marker);
        assertThat(search(next, marker)).isEmpty();
    }

    /**
     * The walk passes through an entry that an earlier, non-transitive redaction erased: an app thread repeated a Slack
     * answer that a redaction without its derived entries erased later, and the delete of the earlier Slack question
     * that the Slack answer read still reaches the thread's answer.
     */
    @Test
    void shouldEraseAnAnswerDerivedThroughAnAnswerThatAnEarlierRedactionErased() {
        Answered opening = answer(main, "Hello", "How can I help?");
        Conversation thread = conversations.openThread(workspace.getId(), opening.answer());
        ConversationTurnService.Submission sourceAsked = turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK,
                        "My private project is named Finch",
                        "slack:" + UUID.randomUUID(),
                        "8.0",
                        null));
        ConversationTurn sourceTurn = claim(sourceAsked);
        Answered source = new Answered(
                sourceTurn.getId(),
                sourceAsked.question().getId(),
                end(sourceTurn, context(sourceTurn).prompt(), "I understand."));
        ConversationTurn slackTurn = claim(turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK,
                        "Give that project a code",
                        "slack:" + UUID.randomUUID(),
                        "9.0",
                        null)));
        String slackPrompt = context(slackTurn).prompt();
        assertThat(sources(slackTurn)).contains(source.question());
        // Written the day before, so the search below does not read these messages as neighbours of its hit.
        jdbc.update(
                "UPDATE conversation_entry SET created_at = created_at - interval '1 day' WHERE workspace_id = ? AND id IN (?, ?)",
                workspace.getId(),
                source.question(),
                source.answer());
        UUID slackAnswer = end(slackTurn, slackPrompt, "The code for Finch is " + marker);
        ConversationTurn searching = claim(ask(thread, "Find the code from Slack"));
        String prompt = context(searching).prompt();
        assertThat(search(searching, marker))
                .extracting(ConversationSearch.SearchHit::entryId)
                .contains(slackAnswer);
        assertThat(sources(searching)).contains(slackAnswer).doesNotContain(source.question(), source.answer());
        UUID derived = end(searching, prompt, "Finch has code " + marker);
        redaction.redact(List.of(slackAnswer));
        assertThat(redacted(slackAnswer, source.question(), derived)).containsExactly(true, false, false);

        entries.deleteMessage(workspace.getId(), source.question());

        assertThat(redacted(derived)).containsExactly(true);
    }

    /** #5278 S1: a Slack disconnect erases the app answer that repeated a Slack answer, through the basis. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseAnAppAnswerDerivedFromASlackAnswerWhenSlackIsDisconnected(boolean redactSourceFirst) {
        Answered opening = answer(main, "Hello", "How can I help?");
        Conversation thread = conversations.openThread(workspace.getId(), opening.answer());
        ConversationTurn slackTurn = claim(turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK,
                        "Give my project a code",
                        "slack:" + UUID.randomUUID(),
                        "9.0",
                        null)));
        UUID slackAnswer = end(slackTurn, context(slackTurn).prompt(), "The code is " + marker);
        ConversationTurn searching = claim(ask(thread, "Find the code from Slack"));
        String prompt = context(searching).prompt();
        assertThat(search(searching, marker))
                .extracting(ConversationSearch.SearchHit::entryId)
                .contains(slackAnswer);
        UUID derived = end(searching, prompt, "The code is " + marker);

        if (redactSourceFirst) {
            // As retention does: every Slack entry loses its words, and what derives from them keeps its own.
            redaction.redact(jdbc
                    .queryForList(
                            "SELECT id FROM conversation_entry WHERE workspace_id = ? AND surface = 'SLACK'",
                            UUID.class,
                            workspace.getId())
                    .stream()
                    .map(Objects::requireNonNull)
                    .toList());
            assertThat(redacted(slackAnswer, derived)).containsExactly(true, false);
        }
        slackContent.eraseWorkspace(workspace.getId());

        assertThat(redacted(slackAnswer, derived)).containsOnly(true);
        assertThat(redacted(opening.question(), opening.answer())).containsOnly(false);
    }

    /**
     * #5278 S2: a Slack disconnect erases every tool result that could have copied a message, the answers after it, and
     * an answer that read one of those.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheAnswersThatUsedACopyingToolResultWhenSlackIsDisconnected(boolean afterRetention) {
        Copied before = answerAfterRead(main, "Open my notes", "my own notes say hello");
        if (afterRetention) endRetentionOf(before);
        collectedChannel("C" + marker);
        Copied copied = answerAfterRead(main, "Summarize the channel", "the channel said " + marker);
        Answered later = answer(main, "And then?", "Then " + marker + " again.");
        if (afterRetention) endRetentionOf(copied);

        slackContent.eraseWorkspace(workspace.getId());

        assertThat(redacted(copied.result(), copied.answer(), later.answer())).containsOnly(true);
        assertThat(redacted(before.question(), before.answer(), copied.question(), later.question()))
                .containsOnly(false);
    }

    /** Slack only for direct messages: no channel was ever read, so no answer can have used a message of one. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepTheAnswersWhenSlackIsDisconnectedAndNoChannelWasEverRead(boolean afterRetention) {
        Copied copied = answerAfterRead(main, "Open my notes", "my own notes say " + marker);
        if (afterRetention) endRetentionOf(copied);

        slackContent.eraseWorkspace(workspace.getId());

        assertThat(redacted(copied.result(), copied.answer())).containsExactly(true, false);
    }

    /**
     * #5278 S6: a Slack turn's tool result takes no later app answer with it by itself. Only a result from after
     * Hephaestus started to read a channel does.
     */
    @Test
    void shouldKeepALaterAppAnswerThatReadNothingOfSlackWhenSlackIsDisconnected() {
        Answered opening = answer(main, "Hello", "How can I help?");
        Conversation thread = conversations.openThread(workspace.getId(), opening.answer());
        ConversationTurn slackTurn = claim(turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK,
                        "Did we talk about " + marker + "?",
                        "slack:" + UUID.randomUUID(),
                        "9.1",
                        null)));
        String prompt = context(slackTurn).prompt();
        turns.end(
                slackTurn.getWorkspaceId(),
                slackTurn.getId(),
                slackTurn.getAttempt(),
                Objects.requireNonNull(slackTurn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), prompt),
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "call-search",
                                        "read",
                                        JsonNodeFactory.instance.objectNode().put("query", marker)),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "call-search",
                                        "read",
                                        "{\"hits\":[]}",
                                        false),
                                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "No.")),
                        null,
                        null));
        Answered unrelated = answer(thread, "Something else", "An unrelated answer.");

        slackContent.eraseWorkspace(workspace.getId());

        assertThat(redacted(unrelated.answer(), opening.answer())).containsOnly(false);
    }

    /** #5278 S3: a Slack channel erasure erases the same. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheAnswersThatUsedACopyingToolResultWhenASlackChannelIsErased(boolean afterRetention) {
        Answered before = answer(main, "Hello", "How can I help?");
        collectedChannel("C" + marker);
        Copied copied = answerAfterRead(main, "Summarize the channel", "the channel said " + marker);
        Answered later = answer(main, "And then?", "Then " + marker + " again.");
        if (afterRetention) endRetentionOf(copied);

        slackChannels.erase(workspace.getId(), "C" + marker, Instant.now());

        assertThat(redacted(copied.result(), copied.answer(), later.answer())).containsOnly(true);
        assertThat(redacted(before.answer())).containsExactly(false);
    }

    /** Only a result from after the first activation can have copied the channel. A resume starts no new period. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepAnAnswerFromBeforeTheChannelWasReadWhenASlackChannelIsErased(boolean afterRetention) {
        Copied earlier = answerAfterRead(main, "Open my notes", "my own notes say hello");
        if (afterRetention) endRetentionOf(earlier);
        collectedChannel("C" + marker);
        Copied copied = answerAfterRead(main, "Summarize the channel", "the channel said " + marker);
        if (afterRetention) endRetentionOf(copied);
        collectedChannel("C" + marker);

        slackChannels.erase(workspace.getId(), "C" + marker, Instant.now());

        assertThat(redacted(earlier.answer(), copied.answer())).containsExactly(false, true);
    }

    @Test
    void shouldKeepAThreadAnswerWrittenBeforeTheCopyingToolResultWhenASlackChannelIsErased() {
        Answered opening = answer(main, "Hello", "How can I help?");
        Conversation thread = conversations.openThread(workspace.getId(), opening.answer());
        answer(thread, "How do I declare a variable?", "Declare its type and name.");
        answer(thread, "How do I initialize it?", "Assign a value in the declaration.");
        answer(thread, "Can I change it later?", "Yes, if the variable is mutable.");
        Answered older = answer(thread, "Explain semicolons", "They separate statements.");
        collectedChannel("C" + marker);
        Copied copied = answerAfterRead(main, "Summarize the channel", "the channel said " + marker);

        slackChannels.erase(workspace.getId(), "C" + marker, Instant.now());

        assertThat(redacted(copied.result(), copied.answer())).containsOnly(true);
        assertThat(redacted(older.answer())).containsExactly(false);
    }

    /** #5278 S4: the recovery replay of a channel erasure erases the same, up to the recorded cutoff. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheAnswersThatUsedACopyingToolResultWhenAChannelErasureIsReplayed(boolean afterRetention) {
        collectedChannel("C" + marker);
        Copied copied = answerAfterRead(main, "Summarize the channel", "the channel said " + marker);
        Answered later = answer(main, "And then?", "Then " + marker + " again.");
        if (afterRetention) endRetentionOf(copied);
        Instant erasedAt = Instant.now();

        slackChannels.replay(workspace.getId(), "C" + marker, erasedAt, erasedAt.plusSeconds(60), null);
        slackChannels.replay(workspace.getId(), "C" + marker, erasedAt, erasedAt.plusSeconds(60), null);

        assertThat(redacted(copied.result(), copied.answer(), later.answer())).containsOnly(true);
    }

    /**
     * #5543: Slack can deliver a channel deletion after Hephaestus recorded an activation that is later than Slack's
     * deletion time. The channel collected messages, so its erasure takes the answers, and its journal entry says so.
     */
    @Test
    void shouldEraseTheAnswersWhenTheChannelActivatedAfterSlackDeletedItAndBeforeTheErasureRan() {
        collectedChannel("C" + marker);
        Copied copied = answerAfterRead(main, "Summarize the channel", "the channel said " + marker);
        Answered later = answer(main, "And then?", "Then " + marker + " again.");
        Instant deletedInSlack = Instant.now().minus(Duration.ofHours(1));

        slackChannels.erase(workspace.getId(), "C" + marker, deletedInSlack);

        assertThat(redacted(copied.result(), copied.answer(), later.answer())).containsOnly(true);
        assertThat(jdbc.queryForList(
                        "SELECT (refs->>'collected')::boolean FROM privacy_journal"
                                + " WHERE kind = 'SLACK_CHANNEL_ERASED' AND refs->>'workspaceId' = ?"
                                + " AND refs->>'channelId' = ?",
                        Boolean.class,
                        Long.toString(workspace.getId()),
                        "C" + marker))
                .containsExactly(true);
    }

    /** #5543: the replay repeats the decision of the erasure, also for an activation after Slack's deletion time. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheAnswersWhenAChannelErasureThatRecordedTheCollectionIsReplayed(boolean afterRetention) {
        collectedChannel("C" + marker);
        Copied copied = answerAfterRead(main, "Summarize the channel", "the channel said " + marker);
        Answered later = answer(main, "And then?", "Then " + marker + " again.");
        if (afterRetention) endRetentionOf(copied);
        Instant deletedInSlack = Instant.now().minus(Duration.ofHours(1));

        slackChannels.replay(
                workspace.getId(), "C" + marker, deletedInSlack, Instant.now().plusSeconds(60), true);

        assertThat(redacted(copied.result(), copied.answer(), later.answer())).containsOnly(true);
    }

    /** The restored database is from before the activation, so nothing in it can have used the channel. */
    @Test
    void shouldKeepTheAnswersWhenAReplayedErasureFindsNoActivationInTheRestoredHistory() {
        Copied copied = answerAfterRead(main, "Open my notes", "my own notes say " + marker);
        Instant erasedAt = Instant.now();

        slackChannels.replay(workspace.getId(), "C" + marker, erasedAt, erasedAt.plusSeconds(60), true);

        assertThat(redacted(copied.result(), copied.answer())).containsExactly(true, false);
    }

    /** An entry from before the erasure recorded its decision replays from the consent history up to its time. */
    @Test
    void shouldDecideFromTheHistoryUpToTheErasureWhenAReplayedEntryRecordedNoDecision() {
        collectedChannel("C" + marker);
        Copied copied = answerAfterRead(main, "Summarize the channel", "the channel said " + marker);
        Answered later = answer(main, "And then?", "Then " + marker + " again.");
        Instant deletedInSlack = Instant.now().minus(Duration.ofHours(1));

        slackChannels.replay(
                workspace.getId(), "C" + marker, deletedInSlack, Instant.now().plusSeconds(60), null);

        assertThat(redacted(copied.result())).containsExactly(true);
        assertThat(redacted(copied.answer(), later.answer())).containsExactly(false, false);
    }

    /**
     * #5278 S8: a channel that never activated collected nothing, and the removal dialog says so. No answer can have used
     * it, so removing it keeps the developers' answers.
     */
    @Test
    void shouldKeepTheAnswersWhenAChannelThatNeverActivatedIsRemoved() {
        Copied copied = answerAfterRead(main, "Open my notes", "my own notes say " + marker);
        Answered later = answer(main, "And then?", "Then " + marker + " again.");
        SlackMonitoredChannel pending = new SlackMonitoredChannel();
        pending.setWorkspaceId(workspace.getId());
        pending.setSlackTeamId("TPROBE");
        pending.setSlackChannelId("C" + marker);
        pending.setConsentState(SlackMonitoredChannel.ConsentState.PENDING);
        slackMonitoredChannels.save(pending);

        slackConsent.transition(
                workspace.getId(), "C" + marker, SlackMonitoredChannel.ConsentState.REVOKED, "added by mistake");

        assertThat(redacted(copied.answer(), later.answer())).containsExactly(false, false);
    }

    /**
     * #5278 S9: a channel that was active, removed, added again and removed before it activated again collected nothing
     * since its first removal erased what it had, so the second removal keeps the answers written in between.
     */
    @Test
    void shouldKeepTheAnswersWhenAChannelAddedAgainAndNotActivatedIsRemoved() {
        String channelId = "C" + marker;
        SlackMonitoredChannel channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspace.getId());
        channel.setSlackTeamId("TPROBE");
        channel.setSlackChannelId(channelId);
        channel.setConsentState(SlackMonitoredChannel.ConsentState.ACTIVE);
        slackMonitoredChannels.save(channel);
        collectedChannel(channelId);
        slackConsent.transition(
                workspace.getId(), channelId, SlackMonitoredChannel.ConsentState.REVOKED, "first removal");
        // As register() does for a REVOKED row: PENDING again, with its audit row.
        jdbc.update(
                "UPDATE slack_monitored_channel SET consent_state = 'PENDING'"
                        + " WHERE workspace_id = ? AND slack_channel_id = ?",
                workspace.getId(),
                channelId);
        jdbc.update(
                "INSERT INTO slack_channel_consent_event"
                        + " (workspace_id, slack_channel_id, from_state, to_state, created_at)"
                        + " VALUES (?, ?, 'REVOKED', 'PENDING', now())",
                workspace.getId(),
                channelId);
        // Written after the channel's content was erased, so nothing from the channel can be in it.
        Copied copied = answerAfterRead(main, "Open my notes", "my own notes say " + marker);
        Answered later = answer(main, "And then?", "Then " + marker + " again.");

        slackConsent.transition(
                workspace.getId(), channelId, SlackMonitoredChannel.ConsentState.REVOKED, "added by mistake");

        assertThat(redacted(copied.result())).containsExactly(true);
        assertThat(redacted(copied.answer(), later.answer())).containsExactly(false, false);
    }

    /** An attempt that started before attempts recorded their basis can still search; what it stores stays unproven. */
    @Test
    void shouldSearchUnboundForAnAttemptStartedBeforeBasesWereRecorded() {
        Answered earlier = answer(main, "Which base image?", "Pin " + marker + " by digest.");
        ConversationTurn running = claim(ask(main, "What did we decide?"));
        jdbc.update(
                "UPDATE conversation_turn SET basis_id = NULL WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                running.getId());

        assertThat(search(running, marker))
                .extracting(ConversationSearch.SearchHit::entryId)
                .contains(earlier.answer());

        UUID answer = end(running, context(running).prompt(), "Pin by digest.");
        assertThat(entryRepository.findById(answer).orElseThrow().getBasisId()).isNull();
    }

    /** An attempt that read an entry erased while it ran keeps only skeletons and fails, also without a fence. */
    @Test
    void shouldStoreNoWordsOfAnAttemptWhenAnEntryItReadIsErasedWhileItRuns() {
        Answered earlier = answer(main, "Which base image?", "Pin " + marker + " by digest.");
        ConversationTurn running = claim(ask(main, "Why?"));
        String prompt = context(running).prompt();
        // A redaction that fences no running turn, as a Slack disconnect's.
        redaction.redact(List.of(earlier.answer()));

        UUID stored = end(running, prompt, "Because " + marker + " drifts.");

        assertThat(redacted(stored)).containsOnly(true);
        assertThat(entryRepository.findById(stored).orElseThrow().getText()).doesNotContain(marker);
        ConversationTurn ended = turnRepository.findById(running.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getFailureCause()).isEqualTo(ConversationTurn.CONTEXT_CHANGED_CAUSE);
    }

    /** A failed attempt stores its summary. When the summary's source is gone, that is the cause, not the host's. */
    @Test
    void shouldKeepTheChangedContextAsTheCauseWhenTheHostReportsAnotherFailure() {
        Answered earlier = answer(main, "Which base image?", "Pin " + marker + " by digest.");
        ConversationTurnService.Submission asked = ask(main, "Why?");
        ConversationTurn running = claim(asked);
        String prompt = context(running).prompt();
        assertThat(sources(running)).contains(earlier.answer());
        ConversationEntry question =
                entries.require(workspace.getId(), asked.question().getId());
        redaction.redact(List.of(earlier.answer()));

        completion.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.FAILED,
                        List.of(
                                ConversationLedgerFixtures.compaction(
                                        ConversationLedgerFixtures.piId(),
                                        "Talked about " + marker + ".",
                                        ConversationLedgerFixtures.piIdOf(question)),
                                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), prompt)),
                        "Hephaestus could not finish this reply.",
                        ConversationTurn.SANDBOX_REPORTED_CAUSE + "ERROR: provider_unavailable",
                        null,
                        null));

        ConversationTurn ended = turnRepository.findById(running.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getFailureCause()).isEqualTo(ConversationTurn.CONTEXT_CHANGED_CAUSE);
    }

    /**
     * #5277: the situation quotes an open thread's anchor that the path no longer holds, because a summary replaced it.
     * The basis records the quoted anchor itself, so its erasure reaches the attempt directly, not only through the
     * summary that covers the anchor.
     */
    @Test
    void shouldBindAnAnchorThatTheSituationQuotesWhenASummaryReplacedItInThePath() {
        Answered anchored = summarizedAnchor();
        ConversationTurn running = claim(ask(main, "What threads are open?"));
        String prompt = context(running).prompt();
        assertThat(sources(running)).doesNotContain(anchored.answer());

        assertThat(situation(running)).contains(marker);
        assertThat(sources(running)).contains(anchored.answer());
        UUID stored = end(running, prompt, "One thread, on the image.");
        // A source erasure that takes back the anchor, as a feedback withdrawal does.
        redaction.redactWithDerived(List.of(anchored.answer()));

        assertThat(redacted(stored)).containsOnly(true);
    }

    /** #5277: an anchor erased after the situation quoted it and before the attempt ends leaves no words of the attempt. */
    @Test
    void shouldStoreNoWordsOfAnAttemptWhenTheAnchorItsSituationQuotedIsErasedWhileItRuns() {
        Answered anchored = summarizedAnchor();
        ConversationTurn running = claim(ask(main, "What threads are open?"));
        String prompt = context(running).prompt();
        assertThat(situation(running)).contains(marker);
        assertThat(sources(running)).contains(anchored.answer());
        redaction.redactWithDerived(List.of(anchored.answer()));

        UUID stored = end(running, prompt, "The thread on " + marker + ".");

        assertThat(redacted(stored)).containsOnly(true);
        assertThat(turnRepository.findById(running.getId()).orElseThrow().getFailureCause())
                .isEqualTo(ConversationTurn.CONTEXT_CHANGED_CAUSE);
    }

    /** An anchor erased before the situation renders is neither quoted nor bound. */
    @Test
    void shouldNeitherQuoteNorBindAnAnchorErasedBeforeTheSituationRenders() {
        Answered anchored = summarizedAnchor();
        redaction.redactWithDerived(List.of(anchored.answer()));
        ConversationTurn running = claim(ask(main, "What threads are open?"));
        context(running);

        assertThat(situation(running)).doesNotContain(marker).contains("a message whose words are not available");
        assertThat(sources(running)).doesNotContain(anchored.answer());
    }

    /** A legacy entry of unknown basis stays the owner's app history: shown and exported, never read by Hephaestus. */
    @Test
    void shouldKeepAnEntryOfUnknownBasisInTheAppButOutOfTheContextAndSearch() {
        Answered legacy = answer(main, "Which base image?", "Pin " + marker + " by digest.");
        // As an attempt stored it before attempts recorded their basis.
        jdbc.update(
                "UPDATE conversation_entry SET basis_id = NULL WHERE workspace_id = ? AND turn_id = ?",
                workspace.getId(),
                legacy.turn());

        assertThat(entryRepository.isShown(workspace.getId(), legacy.answer())).isTrue();
        assertThat(entryRepository.findOwnMessages(developer))
                .anyMatch(message -> message.getText().contains(marker));
        ConversationTurn next = claim(ask(main, "And in CI?"));
        ConversationContextPathBuilder.TurnContext context = context(next);
        assertThat(context.entries()).hasSize(1);
        assertThat(context.entries().toString()).doesNotContain(marker);
        assertThat(search(next, marker)).isEmpty();
        assertThat(sources(next)).containsExactlyInAnyOrder(legacy.question(), context.questionEntryId());
    }

    /**
     * The write cost of the basis per turn: one row for each entry that the context releases, plus the question. It logs
     * the time of the binding against the time of the whole context read, the hot read it adds to.
     */
    @Test
    void shouldBindOneRowForEachReleasedEntryOfEachTurn() {
        List<String> costs = new ArrayList<>();
        for (int turn = 1; turn <= 12; turn++) {
            ConversationTurn running = claim(ask(main, "Question " + turn));
            long started = System.nanoTime();
            ConversationContextPathBuilder.TurnContext context = context(running);
            Duration read = Duration.ofNanos(System.nanoTime() - started);
            List<UUID> released = new ArrayList<>(sources(running));
            assertThat(released).hasSize(context.entries().size() + 1);
            long bindStarted = System.nanoTime();
            transactions.executeWithoutResult(status -> basis.bind(workspace.getId(), UUID.randomUUID(), released));
            Duration bind = Duration.ofNanos(System.nanoTime() - bindStarted);
            costs.add("turn=%d rows=%d context_ms=%.2f bind_ms=%.2f"
                    .formatted(turn, released.size(), read.toNanos() / 1e6, bind.toNanos() / 1e6));
            end(running, context.prompt(), "Answer " + turn);
        }
        costs.forEach(line -> log.atInfo().log("basis write cost {}", line));
    }

    private record Answered(UUID turn, UUID question, UUID answer) {}

    private record Copied(UUID question, UUID result, UUID answer) {}

    /** A channel that activated once, so Hephaestus collected its messages. */
    private void collectedChannel(String channelId) {
        jdbc.update(
                "INSERT INTO slack_channel_consent_event (workspace_id, slack_channel_id, to_state, created_at)"
                        + " VALUES (?, ?, 'ACTIVE', ?)",
                workspace.getId(),
                channelId,
                Timestamp.from(Instant.now()));
    }

    /** As the Slack retention does: the result is erased, and the answers after it stay. */
    private void endRetentionOf(Copied copied) {
        redaction.redact(List.of(copied.result()));
        assertThat(redacted(copied.result(), copied.answer())).containsExactly(true, false);
    }

    /** One turn that reads its context, calls {@code read}, and stores the result and one answer. */
    private Copied answerAfterRead(Conversation conversation, String question, String read) {
        ConversationTurnService.Submission asked = ask(conversation, question);
        ConversationTurn turn = claim(asked);
        String prompt = context(turn).prompt();
        List<JsonNode> appended = List.of(
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), prompt),
                ConversationLedgerFixtures.toolCall(
                        ConversationLedgerFixtures.piId(),
                        "call-read",
                        "read",
                        JsonNodeFactory.instance.objectNode().put("path", "slack/channel.md")),
                ConversationLedgerFixtures.toolResult(
                        ConversationLedgerFixtures.piId(), "call-read", "read", read, false),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "It said " + read + "."));
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, appended, null, null));
        List<ConversationEntry> stored =
                ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId());
        UUID result = stored.stream()
                .filter(entry -> entry.getKind() == ConversationEntry.Kind.TOOL_RESULT)
                .map(ConversationEntry::getId)
                .findFirst()
                .orElseThrow();
        UUID answer = stored.stream()
                .filter(entry -> entry.getKind() == ConversationEntry.Kind.ANSWER)
                .map(ConversationEntry::getId)
                .reduce((first, second) -> second)
                .orElseThrow();
        return new Copied(asked.question().getId(), result, answer);
    }

    /** One turn that reads its context and stores one answer. */
    private Answered answer(Conversation conversation, String question, String answer) {
        ConversationTurnService.Submission asked = ask(conversation, question);
        ConversationTurn turn = claim(asked);
        String prompt = context(turn).prompt();
        return new Answered(turn.getId(), asked.question().getId(), end(turn, prompt, answer));
    }

    /**
     * An answer that holds the marker and anchors an open thread, before a summary that the path starts at: the path of a
     * later main-conversation turn no longer holds it, but its situation quotes it.
     */
    private Answered summarizedAnchor() {
        Answered anchored = answer(main, "Which base image?", "Pin " + marker + " by digest.");
        Conversation thread = conversations.openThread(workspace.getId(), anchored.answer());
        answer(thread, "Why?", "A tag can move.");
        ConversationTurnService.Submission kept = ask(main, "Kept question");
        ConversationTurn keptTurn = claim(kept);
        end(keptTurn, context(keptTurn).prompt(), "Kept answer");
        ConversationEntry keptQuestion =
                entries.require(workspace.getId(), kept.question().getId());
        String summary = "Talked about images.";
        entries.append(
                workspace.getId(),
                main.getId(),
                new ConversationEntryDraft(
                                ConversationEntry.Kind.SUMMARY,
                                ConversationEntry.Surface.APP,
                                summary,
                                ConversationLedgerFixtures.compaction(
                                        ConversationLedgerFixtures.piId(),
                                        summary,
                                        ConversationLedgerFixtures.piIdOf(keptQuestion)),
                                keptTurn.getId(),
                                null,
                                null)
                        .withBasis(UUID.randomUUID()));
        return anchored;
    }

    private String situation(ConversationTurn turn) {
        return situations.render(workspace.getId(), turn.getId(), BERLIN);
    }

    private ConversationTurnService.Submission ask(Conversation conversation, String text) {
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, UUID.randomUUID().toString(), null, null));
    }

    private ConversationTurn claim(ConversationTurnService.Submission submission) {
        return claims.claim(submission.turn());
    }

    private ConversationContextPathBuilder.TurnContext context(ConversationTurn turn) {
        return paths.forTurn(workspace.getId(), turn.getId(), BERLIN);
    }

    private List<ConversationSearch.SearchHit> search(ConversationTurn turn, String query) {
        return searches.searchForTurn(
                workspace.getId(),
                turn.getId(),
                new ConversationSearch.SearchQuery(query, ConversationSearch.SearchScope.ALL, null, null, 20));
    }

    /** Ends the turn with its question's Pi entry and one answer, and returns the answer's entry id. */
    private UUID end(ConversationTurn turn, String prompt, String answer) {
        List<JsonNode> appended = List.of(
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), prompt),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), answer));
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, appended, null, null));
        return ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId()).stream()
                .filter(entry -> entry.getKind() == ConversationEntry.Kind.ANSWER)
                .map(ConversationEntry::getId)
                .reduce((first, second) -> second)
                .orElseThrow();
    }

    private UUID attemptBasis(ConversationTurn turn) {
        return Objects.requireNonNull(
                turnRepository.findById(turn.getId()).orElseThrow().getBasisId());
    }

    private Set<UUID> sources(ConversationTurn turn) {
        return jdbc
                .queryForList(
                        "SELECT entry_id FROM text_source"
                                + " WHERE workspace_id = ? AND basis_id = ? AND source_kind = 'ENTRY'",
                        UUID.class,
                        workspace.getId(),
                        attemptBasis(turn))
                .stream()
                .map(Objects::requireNonNull)
                .collect(Collectors.toSet());
    }

    private List<Integer> revisions(ConversationTurn turn) {
        return jdbc
                .queryForList(
                        "SELECT source_revision::int FROM text_source WHERE workspace_id = ? AND basis_id = ? AND source_kind = 'ENTRY'",
                        Integer.class,
                        workspace.getId(),
                        attemptBasis(turn))
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private List<Boolean> redacted(UUID... ids) {
        List<Boolean> redacted = new ArrayList<>();
        for (UUID id : ids) {
            redacted.add(entryRepository.findById(id).orElseThrow().isRedacted());
        }
        return redacted;
    }
}
