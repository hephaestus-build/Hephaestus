package de.tum.cit.aet.hephaestus.mentoring.conversation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentoring.spi.ConversationFeedback;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The admitted messages and destination of a Slack reply; delivery state belongs to the outbox. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConversationSlackMessages {
    private static final List<ConversationTurn.Status> ENDED = Arrays.stream(ConversationTurn.Status.values())
            .filter(ConversationTurn.Status::isTerminal)
            .toList();

    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final ConversationEntryViews views;
    private final ConversationFeedback feedback;
    private final Removals removals;

    /**
     * A turn asked in Slack, with where its reply goes.
     *
     * @param threadTs the Slack thread to reply in; {@code null} for the top level of the DM
     * @param messages Hephaestus's stored messages of the turn as the app shows them, with the feedback each showed; none
     *     while the turn runs
     * @param firstAnswer whether this is Hephaestus's first answer in Slack in this DM or thread, the one that says it
     *     is an AI system
     */
    public record SlackTurn(
            ConversationTurn turn,
            long accountId,
            @Nullable String teamId,
            String channelId,
            @Nullable String threadTs,
            ConversationEntry question,
            List<ConversationEntryDTO> messages,
            boolean firstAnswer,
            boolean answerRedacted) {

        public boolean inThread() {
            return threadTs != null;
        }

        public @Nullable String questionSlackTs() {
            return question.getSlackTs();
        }

        public boolean questionRedacted() {
            return question.isRedacted();
        }

        /** Hephaestus's answer: the last message of the turn. Its Slack post carries the reply. */
        public @Nullable UUID answerId() {
            return messages.isEmpty() ? null : messages.getLast().id();
        }
    }

    /**
     * The Slack turn, if it is one whose reply can go to Slack: asked in Slack, in a conversation that still knows its
     * Slack DM, and for a thread, on a parent message that Slack knows.
     */
    @Transactional(readOnly = true)
    public Optional<SlackTurn> slackTurn(long workspaceId, UUID turnId) {
        Optional<ConversationTurn> found = turns.findByIdAndWorkspaceId(turnId, workspaceId);
        if (found.isEmpty() || found.get().getSurface() != ConversationTurn.Surface.SLACK) {
            return Optional.empty();
        }
        ConversationTurn turn = found.get();
        Optional<Conversation> conversation =
                conversations.findByIdAndWorkspaceId(turn.getConversationId(), workspaceId);
        if (conversation.isEmpty()) {
            return Optional.empty();
        }
        Optional<Conversation> main = conversation.get().isThread()
                ? conversations.findByIdAndWorkspaceId(conversation.get().rootId(), workspaceId)
                : conversation;
        String channelId = main.map(Conversation::getSlackChannelId).orElse(null);
        if (channelId == null) {
            return Optional.empty();
        }
        String threadTs = null;
        UUID parentEntryId = conversation.get().getParentEntryId();
        if (parentEntryId != null) {
            threadTs = entries.findByIdAndWorkspaceId(parentEntryId, workspaceId)
                    .map(ConversationEntry::getSlackTs)
                    .orElse(null);
            if (threadTs == null) {
                return Optional.empty();
            }
        }
        List<ConversationEntry> answers = entries.findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                workspaceId, turnId, ConversationEntry.Kind.ANSWER);
        List<ConversationEntry> stored =
                answers.stream().filter(entry -> !entry.isRedacted()).toList();
        ConversationEntry question = entries.findStimulus(turn.getWorkspaceId(), turn.getId());
        return Optional.of(new SlackTurn(
                turn,
                conversation.get().getAccountId(),
                main.map(Conversation::getSlackTeamId).orElse(null),
                channelId,
                threadTs,
                question,
                views.shown(conversation.get(), stored),
                !entries.answeredInSlackBefore(
                        workspaceId, Objects.requireNonNull(conversation.get().getId()), question.getSeq()),
                answers.size() > stored.size()));
    }

    /**
     * Records the Slack DM that the question's reply goes to, in the transaction that admits the send's write. Only the
     * attempt that holds the action's lease gets there, so an expired attempt cannot record a DM that it never sent to.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordDestination(long workspaceId, UUID questionId, String teamId, String channelId) {
        entries.setSlackPostDestination(workspaceId, questionId, teamId, channelId);
    }

    /**
     * Forgets the recorded DM of a send that ended without a message in Slack. A redaction deletes the outbox row that
     * says so, and a person's erasure would then take the answer for one that Slack may hold (#5842).
     */
    @Transactional
    public void forgetDestination(long workspaceId, UUID questionId) {
        entries.clearSlackPostDestination(workspaceId, questionId);
    }

    /**
     * The question of the account's ended Slack turn, whose reply the outbox posts. One statement checks the owner and
     * finds the question, so a change of owner cannot fall between two reads, and it reads no content.
     */
    @Transactional(readOnly = true)
    public Optional<UUID> endedSlackQuestion(long workspaceId, long accountId, UUID turnId) {
        return entries.findQuestionOfEndedTurn(
                workspaceId, accountId, turnId, ConversationTurn.Surface.SLACK, ENDED, ConversationEntry.Kind.USER);
    }

    /** The turn of a question, for the outbox's end callback. */
    @Transactional(readOnly = true)
    public Optional<ConversationTurn> turnForQuestion(long workspaceId, UUID questionId) {
        return entries.findByIdAndWorkspaceId(questionId, workspaceId)
                .map(ConversationEntry::getTurnId)
                .flatMap(turn -> turns.findByIdAndWorkspaceId(turn, workspaceId));
    }

    /**
     * Shares the conversations of these entries until the transaction ends, before it locks the action of a reply. An
     * eraser holds their rows while it changes the entries and then locks the actions.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdConversations(long workspaceId, Collection<UUID> entryIds) {
        var _ = conversations.shareTreesOfEntries(workspaceId, entryIds);
    }

    /** Whether a reply can still be attempted after a complete Slack readback found no post. */
    @Transactional(readOnly = true)
    public boolean hasQuestion(long workspaceId, UUID questionId) {
        return !entries.findUnredactedIds(workspaceId, List.of(questionId)).isEmpty();
    }

    /**
     * Shares the feedback before the tree and the question, as an erasure does. The action is locked after them.
     * An ended turn gains no calls. A redaction can remove one, in which case {@link #stillShown} refuses its answer.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean admitReply(
            long workspaceId,
            UUID questionId,
            UUID turnId,
            String team,
            String channel,
            Runnable requireDeliveryAllowed) {
        var succeeded = entries.shownLinkCalls(workspaceId, List.of(turnId));
        if (succeeded.stream().anyMatch(call -> call.tool().equals(ConversationPiEntries.LinkKind.FEEDBACK.tool))) {
            var answers = entries.findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                    workspaceId, turnId, ConversationEntry.Kind.ANSWER);
            feedback.shareForReply(
                    workspaceId,
                    ConversationPiEntries.shownFeedback(turnId, answers, succeeded)
                            .keySet());
        }
        var root = conversations
                .shareTreeOfTurn(workspaceId, turnId)
                .flatMap(id -> conversations.findByIdAndWorkspaceId(id, workspaceId));
        if (root.isEmpty()
                || !team.equals(root.get().getSlackTeamId())
                || !channel.equals(root.get().getSlackChannelId())) return false;
        boolean unchanged =
                entries.lockUnredactedQuestion(workspaceId, questionId, turnId).isPresent();
        if (!unchanged) return false;
        // An admitted erasure of the person deletes the answers in their DM, so no new one may follow it (#5842).
        if (removals.removedAccounts(Set.of(root.get().getAccountId()))
                .contains(root.get().getAccountId())) return false;
        requireDeliveryAllowed.run();
        return true;
    }

    /**
     * Checks the exact messages and quotes the adapter rendered, under the locks of {@link #admitReply}. A refused
     * attempt reads the turn again, so a reply can still send its own words without a withdrawn quote.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean stillShown(long workspaceId, SlackTurn rendered) {
        var messages = rendered.messages();
        if (messages.isEmpty()) return true;
        var ids = messages.stream().map(ConversationEntryDTO::id).toList();
        if (entries.findUnredactedIds(workspaceId, ids).size() != ids.size()) return false;
        if (messages.stream().flatMap(message -> message.links().stream()).noneMatch(ConversationLinkDTO::available))
            return true;
        var turn = rendered.turn();
        var conversation = conversations.findByIdAndWorkspaceId(turn.getConversationId(), workspaceId);
        if (conversation.isEmpty() || conversation.get().getAccountId() != rendered.accountId()) return false;
        var answers = entries.findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                workspaceId, turn.getId(), ConversationEntry.Kind.ANSWER);
        var current =
                views.links(conversation.get(), answers, entries.shownLinkCalls(workspaceId, List.of(turn.getId())));
        for (var message : messages) {
            var links = current.getOrDefault(message.id(), List.of());
            for (var link : message.links()) {
                if (link.available() && !links.contains(link)) return false;
            }
        }
        return true;
    }

    /** Binds an admitted ledger message to the Slack message that confirmed it. */
    @Transactional
    public void link(long workspaceId, UUID entryId, String ts) {
        entries.setSlackTs(workspaceId, entryId, ts);
    }

    /**
     * Keeps the timestamp of a reply that Slack confirmed after its answer was redacted or its conversation lost its
     * DM. The message is still in Slack, and a person's erasure deletes it by this timestamp (#5842).
     */
    @Transactional
    public void linkTakenBack(long workspaceId, UUID turnId, String ts) {
        entries.setSlackTsOfLastAnswer(workspaceId, turnId, ts);
    }
}
