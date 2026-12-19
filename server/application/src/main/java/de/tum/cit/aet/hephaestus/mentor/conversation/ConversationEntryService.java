package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.core.EvaluationObservations;
import de.tum.cit.aet.hephaestus.core.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TurnRuns;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.node.ObjectNode;

/**
 * Appends to and changes the Hephaestus conversation ledger: sequence numbers, votes, Slack edits, redaction and
 * past-conversation search. Callers authorize the developer before they call.
 */
@Service
@RequiredArgsConstructor
public class ConversationEntryService {
    private static final Logger log = LoggerFactory.getLogger(ConversationEntryService.class);

    /** The most hits {@code search_conversation} returns. */
    public static final int MAX_SEARCH_HITS = 20;

    private @Nullable EvaluationObservations evaluation;

    @Autowired(required = false)
    void observeEvaluation(EvaluationObservations observer) {
        evaluation = observer;
    }

    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final ConversationRedaction redaction;
    private final ConversationContextPathBuilder paths;
    private final PersonDataWriteFence writeFence;
    private final ApplicationEventPublisher events;
    private final TurnRuns runs;
    private final Clock clock;
    private final ConversationSlackReplies slackReplies;
    private final PrivacyJournal journal;
    private final ConversationBasis basis;

    public enum SearchScope {
        MAIN,
        /** The conversation the search runs in. */
        THIS,
        /** The main conversation and all its threads. */
        ALL,
    }

    /**
     * What {@code search_conversation} asks for.
     *
     * @param query websearch syntax; {@code null} or blank lists the newest messages
     * @param limit capped at {@link #MAX_SEARCH_HITS}
     */
    public record SearchQuery(
            @Nullable String query,
            SearchScope scope,
            @Nullable Instant before,
            @Nullable Instant after,
            int limit) {}

    public record SearchHit(
            UUID entryId,
            UUID conversationId,
            Instant createdAt,
            ConversationEntry.Surface surface,
            ConversationEntry.Kind kind,
            String excerpt) {}

    /**
     * Appends an entry with the conversation's next sequence number, under the locks of {@link #lockWithTree}.
     */
    @Transactional
    public ConversationEntry append(long workspaceId, UUID conversationId, ConversationEntryDraft draft) {
        Conversation conversation = lockWithTree(workspaceId, conversationId);
        ConversationEntry entry = insert(conversation, draft);
        appended(conversation, List.of(entry));
        return entry;
    }

    /** @param inserted whether this call wrote the entry; {@code false} when an earlier request with its id did */
    public record Appended(ConversationEntry entry, boolean inserted) {}

    /**
     * Appends a server-written entry once per {@code requestId}: a repeated request returns the entry the first one
     * wrote. The conversation lock serializes concurrent requests, so exactly one of them inserts. A request id
     * already used elsewhere is rejected.
     */
    @Transactional
    public Appended appendOnce(long workspaceId, UUID conversationId, ConversationEntryDraft draft) {
        String requestId = Objects.requireNonNull(draft.requestId(), "An idempotent append needs a request id");
        Conversation conversation = lockWithTree(workspaceId, conversationId);
        Optional<ConversationEntry> earlier = entries.findByWorkspaceIdAndRequestId(workspaceId, requestId);
        if (earlier.isPresent()) {
            ConversationEntry entry = earlier.get();
            if (!entry.getConversationId().equals(conversationId) || entry.getKind() != draft.kind()) {
                throw new ConversationRejectedException(ConversationRejectedException.Reason.REQUEST_ID_REUSED);
            }
            return new Appended(entry, false);
        }
        ConversationEntry entry = insert(conversation, draft);
        appended(conversation, List.of(entry));
        return new Appended(entry, true);
    }

    @Transactional(readOnly = true)
    public boolean exists(long workspaceId, String requestId) {
        return entries.existsByWorkspaceIdAndRequestId(workspaceId, requestId);
    }

    @Transactional(readOnly = true)
    public Optional<ConversationEntry> find(long workspaceId, UUID entryId) {
        var found = entries.findByIdAndWorkspaceId(entryId, workspaceId);
        if (evaluation != null && found.isPresent())
            evaluation.record(new EvaluationObservations.RecordRead(workspaceId, entryId));
        return found;
    }

    /**
     * Sets or clears the developer's vote on one of Hephaestus's messages. The update itself refuses an erased message, so
     * a vote cannot write over a redaction that committed first.
     */
    @Transactional
    public ConversationEntry vote(long workspaceId, UUID entryId, ConversationEntry.@Nullable Vote vote) {
        ConversationEntry entry = require(workspaceId, entryId);
        long accountId = holdWrite(workspaceId, entry.getConversationId());
        if (entries.vote(workspaceId, entryId, vote) == 0) {
            throw new ConversationRejectedException(ConversationRejectedException.Reason.NOT_VOTABLE);
        }
        changed(workspaceId, entry.getConversationId(), accountId, entryId);
        return require(workspaceId, entryId);
    }

    /**
     * Replaces the text of a Slack message the developer edited, and marks it edited. Hephaestus does not answer it again.
     * Every summary and search result that copied its earlier words is erased, so Hephaestus reads only the new text. The
     * same text again changes nothing. The update itself refuses a deleted message.
     */
    @Transactional
    public ConversationEntry editSlackMessage(long workspaceId, UUID conversationId, String slackTs, String text) {
        long accountId = holdWrite(workspaceId, conversationId);
        ConversationEntry entry = entries.findByWorkspaceIdAndConversationIdAndSlackTs(
                        workspaceId, conversationId, slackTs)
                .orElseThrow(() -> new EntityNotFoundException("ConversationEntry", slackTs));
        if (!isSlackQuestion(entry)) {
            throw new ConversationRejectedException(ConversationRejectedException.Reason.NOT_EDITABLE);
        }
        if (!entry.isRedacted() && entry.getText().equals(text)) {
            return entry;
        }
        // The tree first, as a redaction does (ConversationRedaction), so a running turn's context read sees one
        // version.
        entries.lockTreesOf(new UUID[] {entry.getId()});
        if (entries.editSlackMessage(workspaceId, entry.getId(), text) == 0) {
            throw new ConversationRejectedException(ConversationRejectedException.Reason.NOT_EDITABLE);
        }
        redaction.eraseCopiesOf(List.of(entry.getId()));
        // The update cleared the persistence context. Use the revision the database assigned under the tree lock.
        ConversationEntry edited = require(workspaceId, entry.getId());
        journal.record(
                PrivacyJournalKind.ENTRY_DELETED,
                Map.of(
                        "workspaceId",
                        workspaceId,
                        "accountId",
                        accountId,
                        "entryId",
                        edited.getId(),
                        "beforeRevision",
                        (long) edited.getRevision()));
        changed(workspaceId, conversationId, accountId, entry.getId());
        return edited;
    }

    /** A backup can hold the earlier words but cannot supply the replacement. Erase only the earlier revision. */
    @Transactional
    public void eraseBeforeRevision(long workspaceId, UUID entryId, long beforeRevision) {
        var restored = entries.findByIdAndWorkspaceId(entryId, workspaceId);
        if (restored.isEmpty()) return;
        var entry = restored.get();
        if (!isSlackQuestion(entry))
            throw new ConversationRejectedException(ConversationRejectedException.Reason.NOT_EDITABLE);
        if (entry.isRedacted() || entry.getRevision() >= beforeRevision) return;
        // The restore can predate an account merge. The restored owner holds the copies and the export.
        // Like a live edit, remove copies but keep answers that read the earlier words.
        redaction.removeHistory(workspaceId, entry.getAccountId(), List.of(entryId));
    }

    /** Holds the write fence of the conversation's owner ({@link ConversationService#holdWrite}). */
    private long holdWrite(long workspaceId, UUID conversationId) {
        long accountId = conversations
                .findAccountIdByIdAndWorkspaceId(conversationId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Conversation", conversationId.toString()));
        ConversationService.holdWrite(writeFence, accountId);
        return accountId;
    }

    /** The Slack message's entry in a conversation, if Hephaestus stored it. */
    @Transactional(readOnly = true)
    public Optional<ConversationEntry> findBySlackTs(long workspaceId, UUID conversationId, String slackTs) {
        return entries.findByWorkspaceIdAndConversationIdAndSlackTs(workspaceId, conversationId, slackTs);
    }

    /** The original Slack question, including a thread reply, under its unique submission key. */
    @Transactional(readOnly = true)
    public Optional<ConversationEntry> findSlackMessage(long workspaceId, String requestId) {
        return entries.findByWorkspaceIdAndRequestId(workspaceId, requestId)
                .filter(ConversationEntryService::isSlackQuestion);
    }

    private static boolean isSlackQuestion(ConversationEntry entry) {
        return entry.getKind() == ConversationEntry.Kind.USER && entry.getSurface() == ConversationEntry.Surface.SLACK;
    }

    /**
     * Deletes a message the developer wrote: its content, every copy of it and every entry derived from it
     * ({@link ConversationRedaction#deleteHistory}). Its turn stops if it has not ended: Hephaestus must not answer words the
     * developer took back. Deleting it again changes nothing.
     */
    @Transactional
    public void deleteMessage(long workspaceId, UUID entryId) {
        ConversationEntry entry = require(workspaceId, entryId);
        if (entry.getKind() != ConversationEntry.Kind.USER) {
            throw new ConversationRejectedException(ConversationRejectedException.Reason.NOT_DELETABLE);
        }
        if (entry.isRedacted()) {
            journal.confirmPending(
                    PrivacyJournalKind.ENTRY_DELETED, Map.of("workspaceId", workspaceId, "entryId", entryId));
            return;
        }
        if (!redaction.deleteHistory(workspaceId, entry.getAccountId(), List.of(entryId))) return;
        journal.record(PrivacyJournalKind.ENTRY_DELETED, Map.of("workspaceId", workspaceId, "entryId", entryId));
        // An erasure recovery manifest lists this delete after its recovery point, so a rolled-back delete logs
        // nothing.
        // The conversation module does not depend on observability, so the keys are literals; they hold ids, never
        // words.
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "conversation.message_deleted")
                .addKeyValue("workspace.id", workspaceId)
                .addKeyValue("conversation.entry.id", entryId)
                .log("A developer's conversation message was deleted"));
    }

    /**
     * Erases every entry written on the Slack surface in a workspace when its Slack content is erased: the developers'
     * Slack messages and everything Hephaestus wrote in Slack turns, with every entry derived from them. Slack turns
     * that have not ended stop.
     */
    @Transactional
    public void redactSlackEntries(long workspaceId) {
        for (ConversationTurn turn :
                turns.findActiveByWorkspaceIdAndSurface(workspaceId, ConversationTurn.Surface.SLACK)) {
            turns.lockById(turn.getId()).ifPresent(this::stop);
        }
        redaction.redactWithDerived(
                entries.findIdsByWorkspaceIdAndSurface(workspaceId, ConversationEntry.Surface.SLACK));
    }

    /**
     * Erases every tool result of a workspace that can copy anyone's data
     * ({@link ConversationEntryRepository#COPIES_PERSON_DATA}), with every copy of them, when a source that they could
     * have read leaves the workspace. No record says which source a result copied.
     *
     * @param cutoff the recorded copy-erasure cutoff on replay, or null to erase all existing results
     * @param withDerivedAnswers whether the answers that may have used the results go too, with what derives from them:
     *     only when the source held data that a result could have copied
     * @return the latest creation time of the selected results, if any
     */
    @Transactional
    public Optional<Instant> redactCopyingToolResults(
            long workspaceId, @Nullable Instant cutoff, boolean withDerivedAnswers) {
        var results = entries.findUnredactedCopyingToolResults(workspaceId, cutoff);
        var ids = results.stream()
                .map(ConversationEntryRepository.CopyingToolResult::getId)
                .toList();
        if (withDerivedAnswers) redaction.redactWithDerived(ids);
        else redaction.redact(ids);
        return results.stream()
                .map(ConversationEntryRepository.CopyingToolResult::getCreatedAt)
                .max(Instant::compareTo);
    }

    /**
     * {@code search_conversation} of a turn's started attempt: {@link #search} in the turn's conversation, over the
     * surfaces the turn can read ({@link ConversationTurn.Surface#readable}), with each hit
     * bound to the attempt's basis before the hits leave ({@link ConversationBasis}). It reads under a shared lock of
     * the tree's main conversation row, as the turn's context does, so no redaction commits between the read and the
     * binding. An attempt that started before attempts recorded their basis has none: it searches unbound, and what it
     * stores has unknown sources ({@link ConversationEntryRepository#UNPROVEN}).
     */
    @Transactional
    public List<SearchHit> searchForTurn(long workspaceId, UUID turnId, SearchQuery search) {
        ConversationTurn turn = turns.findByIdAndWorkspaceId(turnId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("ConversationTurn", turnId.toString()));
        UUID attemptBasis = turn.getBasisId();
        Conversation conversation = conversations
                .findByIdAndWorkspaceId(turn.getConversationId(), workspaceId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Conversation", turn.getConversationId().toString()));
        conversations.shareByIdAndWorkspaceId(conversation.rootId(), workspaceId);
        List<SearchHit> hits = search(
                workspaceId, turn.getConversationId(), search, turn.getSurface().readable());
        if (attemptBasis != null) {
            basis.bind(
                    workspaceId,
                    attemptBasis,
                    hits.stream().map(SearchHit::entryId).toList());
        }
        return hits;
    }

    /**
     * Full-text search over the entries on these surfaces of a conversation tree ({@link
     * ConversationEntryRepository#searchByWorkspaceId}). It reads in the caller's transaction, if there is one: {@link
     * #searchForTurn} holds the tree's lock through it.
     */
    public List<SearchHit> search(
            long workspaceId, UUID conversationId, SearchQuery search, Set<ConversationEntry.Surface> surfaces) {
        Conversation conversation = conversations
                .findByIdAndWorkspaceId(conversationId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Conversation", conversationId.toString()));
        List<UUID> scoped = new ArrayList<>();
        switch (search.scope()) {
            case MAIN -> scoped.add(conversation.rootId());
            case THIS -> scoped.add(conversation.getId());
            case ALL -> {
                scoped.add(conversation.rootId());
                conversations.findByWorkspaceIdAndParentConversationId(workspaceId, conversation.rootId()).stream()
                        .map(Conversation::getId)
                        .forEach(scoped::add);
            }
        }
        String asked = search.query();
        String query = asked == null || asked.isBlank() ? null : asked;
        return entries
                .searchByWorkspaceId(
                        workspaceId,
                        scoped,
                        surfaces.stream().map(Enum::name).toList(),
                        query,
                        search.before(),
                        search.after())
                .stream()
                .limit(Math.clamp(search.limit(), 1, MAX_SEARCH_HITS))
                .map(hit -> new SearchHit(
                        hit.getId(),
                        hit.getConversationId(),
                        hit.getCreatedAt(),
                        ConversationEntry.Surface.valueOf(hit.getSurface()),
                        ConversationEntry.Kind.valueOf(hit.getKind()),
                        hit.getExcerpt()))
                .toList();
    }

    ConversationEntry require(long workspaceId, UUID entryId) {
        return entries.findByIdAndWorkspaceId(entryId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("ConversationEntry", entryId.toString()));
    }

    /**
     * Appends to a conversation that the caller's transaction locked with {@link #lockWithTree}. The caller tells listeners with
     * {@link #appended} once it appended all it appends.
     */
    ConversationEntry insert(Conversation conversation, ConversationEntryDraft draft) {
        Instant now = clock.instant();
        long seq = entries.findMaxSeqByWorkspaceIdAndConversationId(conversation.getWorkspaceId(), conversation.getId())
                + 1;
        ConversationEntryDraft stored =
                draft.kind() == ConversationEntry.Kind.SUMMARY ? withCoverage(conversation, draft) : draft;
        ConversationEntry entry = entries.saveAndFlush(new ConversationEntry(conversation, seq, stored, now));
        conversation.touch(now);
        return entry;
    }

    /** Tells listeners about the messages among these entries; the app shows no other kind. */
    void appended(Conversation conversation, List<ConversationEntry> appended) {
        List<UUID> messages = appended.stream()
                .filter(entry -> entry.getKind().isMessage())
                .map(ConversationEntry::getId)
                .toList();
        ConversationLedgerEvents.EntryChanged.of(
                        conversation.getWorkspaceId(), conversation.getId(), conversation.getAccountId(), messages)
                .forEach(events::publishEvent);
    }

    Conversation lock(long workspaceId, UUID conversationId) {
        return conversations
                .lockByIdAndWorkspaceId(conversationId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Conversation", conversationId.toString()));
    }

    /**
     * Locks a conversation for an append: its main conversation's row first, as a redaction does
     * ({@link ConversationRedaction}), then a thread's own row. An append may copy its tree's history, and a delete of
     * the whole conversation ({@link ConversationDeletions}) locks only the main row, so every append takes it.
     */
    Conversation lockWithTree(long workspaceId, UUID conversationId) {
        Conversation conversation = conversations
                .findByIdAndWorkspaceId(conversationId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Conversation", conversationId.toString()));
        if (conversation.isThread()) {
            lock(workspaceId, conversation.rootId());
        }
        return lock(workspaceId, conversationId);
    }

    /** Records the summary's {@code fromSeq..toSeq} coverage for {@link ConversationRedaction}. */
    private ConversationEntryDraft withCoverage(Conversation conversation, ConversationEntryDraft draft) {
        if (!(draft.payload() instanceof ObjectNode summary)) {
            throw new IllegalArgumentException("A summary stores Pi's compaction entry");
        }
        ConversationContextPathBuilder.Coverage coverage =
                paths.coverage(conversation, summary.path("firstKeptEntryId").asString(null));
        ObjectNode covered = summary.deepCopy();
        covered.put("fromSeq", coverage.fromSeq());
        covered.put("toSeq", coverage.toSeq());
        return new ConversationEntryDraft(
                draft.kind(),
                draft.surface(),
                draft.text(),
                covered,
                draft.turnId(),
                draft.requestId(),
                draft.slackTs(),
                draft.basisId());
    }

    /**
     * Publishes a change of a turn that already waited. A start, an end or a requeue takes or gives back a Hephaestus slot,
     * so the reason every queued turn waits for can change ({@link ConversationTurnWaits}): the slots change once per
     * transaction, however many turns it moves. A stop gives back no slot: a queued turn held none, and a running one
     * keeps its host until the host ends it. It can only let the next question of its own conversation start.
     *
     * @param slotsChanged whether the turn took or gave back a Hephaestus slot
     */
    void turnChanged(ConversationTurn turn, boolean slotsChanged) {
        events.publishEvent(ConversationLedgerEvents.TurnChanged.of(turn));
        // A stop keeps its holder. A terminal slot change commits with the run's end, which the reaper writes after
        // this callback in the same transaction.
        if (turn.getSurface() == ConversationTurn.Surface.SLACK
                && turn.getStatus().isTerminal()
                && (slotsChanged || !turns.isHeld(turn.getId())))
            conversations
                    .findAccountIdByIdAndWorkspaceId(turn.getConversationId(), turn.getWorkspaceId())
                    .ifPresent(accountId -> slackReplies.ended(
                            turn, accountId, entries.findStimulus(turn.getWorkspaceId(), turn.getId())));
        if (slotsChanged) {
            slotsChanged(turn.getWorkspaceId());
        } else if (turn.getStatus().isTerminal()) {
            turns.findByWorkspaceIdAndConversationIdAndStatus(
                            turn.getWorkspaceId(), turn.getConversationId(), ConversationTurn.Status.QUEUED)
                    .forEach(next -> events.publishEvent(ConversationLedgerEvents.TurnChanged.of(next)));
        }
    }

    private void slotsChanged(long workspaceId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            if (TransactionSynchronizationManager.hasResource(ConversationTurnWaits.SlotsChanged.class)) {
                return;
            }
            TransactionSynchronizationManager.bindResource(ConversationTurnWaits.SlotsChanged.class, true);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(
                            ConversationTurnWaits.SlotsChanged.class);
                }
            });
        }
        events.publishEvent(new ConversationTurnWaits.SlotsChanged(workspaceId));
    }

    /** Stops a turn the caller locked, unless it ended, and its run with it ({@link TurnRuns#stopped}). */
    private void stop(ConversationTurn turn) {
        boolean running = turn.getStatus() == ConversationTurn.Status.RUNNING;
        if (turn.stopIfActive(clock.instant())) {
            runs.stopped(turn.getWorkspaceId(), turn.getRunId(), running);
            turnChanged(turn, false);
        }
    }

    private void changed(long workspaceId, UUID conversationId, long accountId, UUID entryId) {
        events.publishEvent(
                new ConversationLedgerEvents.EntryChanged(workspaceId, conversationId, accountId, List.of(entryId)));
    }
}
