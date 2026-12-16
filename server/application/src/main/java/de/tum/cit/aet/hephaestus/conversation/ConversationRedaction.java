package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.conversation.spi.TurnRuns;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Erases entries and every copy of their words: the summaries that could have read them, and the
 * {@code search_conversation} results that quote them. An edit of a Slack message erases only the copies
 * ({@link #eraseCopiesOf}).
 *
 * <ul>
 *   <li>A redacted entry keeps its row and {@code seq}, and loses its text.
 *   <li>A redacted {@code ANSWER} or {@code TOOL_RESULT} entry keeps a Pi skeleton: its tool calls without arguments,
 *       or its result without content, with {@code ERASED} as text. A provider request needs each tool call paired.
 *   <li>A redacted question keeps its Pi id and parent, so a summary that keeps the conversation from it still finds
 *       its place.
 *   <li>A {@code SUMMARY} covers its own conversation's entries in its {@code fromSeq..toSeq} payload range. A
 *       thread's summary may also have read its main conversation, so a redaction there erases the summaries of all
 *       its threads: one more compaction costs less than erased words in Hephaestus's context.
 *   <li>A developer's delete, a person erasure, a Slack disconnect or channel erasure, and advice that loses its text to
 *       an erasure or a withdrawal also erase what derives from the erased entries: every entry whose attempt's basis
 *       read one of them ({@link ConversationBasis}), and on through the entries derived from those. Retention, a
 *       Slack edit and the other redactions keep the derived entries: each has its own retention, and an edit keeps
 *       Hephaestus's answers to the earlier words.
 *   <li>The model's reasoning leaves every assistant message of each conversation tree where a redaction or an edit
 *       erases words. The reasoning that a turn wrote after it read an entry can hold the entry's words, and no
 *       request reads stored reasoning.
 * </ul>
 *
 * <p>A redaction or an edit locks the main conversation row of every tree it changes, in id order, before it reads
 * an entry, then stamps the change by the database clock, as a turn's start is stamped. A turn's context read shares
 * that row and its end locks it, so {@link #eraseStaleCopies} finds every change that the read could have missed.
 */
@Component
@RequiredArgsConstructor
public class ConversationRedaction {

    static final String ERASED = "[This content was erased.]";

    /**
     * At most this many named entries go into one redaction statement. The statement's plan follows the planner's
     * estimate of how many named entries are still unredacted. When the statistics say that almost every entry is
     * redacted, as they do once retention has erased most of a deployment's history, that estimate is near zero and the
     * plan's cost grows with the square of the entries in the statement: 70,001 entries took over 150 s, and the same
     * entries took 2.3 s under fresh statistics (#5784).
     */
    public static final int REDACTION_BATCH = 1_000;

    private static final String SEARCH_CONVERSATION = "search_conversation";

    private final ConversationEntryRepository entries;
    private final ConversationHistoryRemoval historyRemoval;
    private final ConversationTurnRepository turns;
    private final ErasedDigestTurns digestTurns;
    private final TurnRuns runs;
    private final ApplicationEventPublisher events;
    private final ObjectMapper mapper;
    private final ConversationBasis basis;

    /**
     * Redacts history whose retention ended and fences the running turns that can read it in one transaction. What
     * derives from it keeps its own retention.
     */
    @Transactional
    public boolean removeHistory(long workspaceId, long accountId, List<UUID> entryIds) {
        if (!historyRemoval.fence(workspaceId, accountId, entryIds)) return false;
        redactWithCopies(entryIds);
        return true;
    }

    /**
     * Redacts history that the developer took back, with every entry derived from it, and fences the running turns that
     * can read it, in one transaction.
     */
    @Transactional
    public boolean deleteHistory(long workspaceId, long accountId, List<UUID> entryIds) {
        if (!historyRemoval.fence(workspaceId, accountId, entryIds)) return false;
        redactWithCopies(entryIds, true, true);
        return true;
    }

    /** Redacts the entries and every copy of them, in any workspace. */
    @Transactional
    public void redact(Collection<UUID> entryIds) {
        redactWithCopies(entryIds);
    }

    /**
     * Redacts the entries and every copy of them, in any workspace, with the answers that may have used them and what
     * derives from those: a removal that takes back a source.
     */
    @Transactional
    public void redactWithDerived(Collection<UUID> entryIds) {
        redactWithCopies(entryIds, true, true);
    }

    /**
     * Redacts the entries and every copy of them, in any workspace, with every entry whose basis read one of them and what
     * derives from those. A tool result among them takes no later answer with it: the caller knows exactly which entries
     * read the source, as an attempt's basis names them.
     *
     * @return the accounts whose conversations changed
     */
    @Transactional
    public Set<Long> redactWithReaders(Collection<UUID> entryIds) {
        return redactWithCopies(entryIds, false, true).stream()
                .map(ConversationEntryRepository.EntryRef::getAccountId)
                .collect(Collectors.toUnmodifiableSet());
    }

    private void redactWithCopies(Collection<UUID> entryIds) {
        redactWithCopies(entryIds, false, false);
    }

    private List<ConversationEntryRepository.EntryRef> redactWithCopies(
            Collection<UUID> entryIds, boolean withCopiedAnswers, boolean withDerivedAnswers) {
        if (entryIds.isEmpty()) {
            return List.of();
        }
        UUID[] locked = entryIds.stream().distinct().toArray(UUID[]::new);
        entries.lockTreesOf(locked);
        entries.flush();
        Set<UUID> holdingWords = new HashSet<>(entries.unredactedAmong(locked));
        // The batches redact what one statement would: every named entry that held words is a target of its batch, also
        // when an earlier batch redacted it as a copy, so its own copies and readers are found, and such an entry is
        // reported again. The walk to derived entries starts from every named entry, as it does for one statement.
        Map<UUID, ConversationEntryRepository.EntryRef> redacted = new LinkedHashMap<>();
        for (int from = 0; from < locked.length; from += REDACTION_BATCH) {
            UUID[] batch = Arrays.copyOfRange(locked, from, Math.min(locked.length, from + REDACTION_BATCH));
            for (var ref : entries.redactWithCopies(
                    batch,
                    Arrays.stream(batch).filter(holdingWords::contains).toArray(UUID[]::new),
                    ERASED,
                    true,
                    withCopiedAnswers,
                    withDerivedAnswers)) {
                if (ref.getRedactionPending())
                    throw new IllegalStateException("A selected conversation entry was not redacted");
                redacted.putIfAbsent(ref.getId(), ref);
            }
        }
        List<ConversationEntryRepository.EntryRef> messages = new ArrayList<>(redacted.values());
        Set<UUID> erased = new HashSet<>(Arrays.asList(locked));
        messages.forEach(message -> erased.add(message.getId()));
        entries.dropReasoningInTreesOf(erased.toArray(UUID[]::new));
        // Tool results, summaries and system entries are never shown, so only messages change an open conversation.
        Map<Conversation, List<UUID>> byConversation = new LinkedHashMap<>();
        for (ConversationEntryRepository.EntryRef message : messages) {
            UUID turnId = message.getTurnId();
            if ("DIGEST".equals(message.getKind()) && turnId != null) {
                stopErasedDigest(message.getWorkspaceId(), turnId);
            }
            byConversation
                    .computeIfAbsent(
                            new Conversation(
                                    message.getWorkspaceId(), message.getConversationId(), message.getAccountId()),
                            conversation -> new ArrayList<>())
                    .add(message.getId());
        }
        byConversation.forEach((conversation, changed) -> ConversationLedgerEvents.EntryChanged.of(
                        conversation.workspaceId(), conversation.id(), conversation.accountId(), changed)
                .forEach(events::publishEvent));
        return messages;
    }

    private void stopErasedDigest(long workspaceId, UUID turnId) {
        turns.lockByIdAndWorkspaceId(turnId, workspaceId).ifPresent(turn -> {
            digestTurns.stop(turn, turns.databaseClock());
            if (turn.getStatus() == ConversationTurn.Status.STOPPED) {
                // The erased stimulus cannot drive any more work, including a claim that just started it.
                runs.stopped(workspaceId, turn.getRunId(), false);
            }
        });
    }

    private record Conversation(long workspaceId, UUID id, long accountId) {}

    /**
     * Erases every copy of these entries' words, and the stored reasoning of their trees, but keeps the entries: an edit
     * replaced their text. The caller locked
     * their trees before it changed them ({@link ConversationEntryRepository#lockTreesOf}).
     */
    @Transactional
    public void eraseCopiesOf(Collection<UUID> entryIds) {
        if (!entryIds.isEmpty()) {
            entries.flush();
            UUID[] ids = entryIds.toArray(UUID[]::new);
            entries.redactWithCopies(
                    ids, entries.unredactedAmong(ids).toArray(UUID[]::new), ERASED, false, false, false);
            entries.dropReasoningInTreesOf(ids);
        }
    }

    /**
     * Erases the copies an attempt just appended that read an entry erased or edited since the attempt started: a
     * {@code search_conversation} result that quotes one, or a summary whose range holds one. An entry erased or edited
     * before the attempt started was in its path as it is now. It erases every entry that the attempt appended but its
     * question when the attempt read words that were erased since. When an entry of its path was edited since, it also
     * removes the stored reasoning of the attempt's tree. The caller holds the main conversation row of the attempt's tree.
     *
     * <p>A person erasure needs no check here: its step holds the context fence of each workspace it erases in and revokes
     * their sandboxes ({@link ConversationContextFence}), so an attempt there either ended before the step selected, or
     * cannot end after it.
     *
     * @param attempt the turn whose attempt appended the entries, with its start and its basis
     * @return whether a source of the attempt's basis was erased after the attempt read it: an entry, or an advice
     *     revision that lost its text ({@link ConversationBasis#lostSource})
     */
    @Transactional
    public boolean eraseStaleCopies(ConversationTurn attempt, List<ConversationEntry> appended) {
        Instant attemptStart = Objects.requireNonNull(attempt.getStartedAt(), "A held turn has started");
        UUID attemptBasis = attempt.getBasisId();
        boolean basisLost = attemptBasis != null && basis.lostSource(attempt.getWorkspaceId(), attemptBasis);
        List<UUID> stale = new ArrayList<>();
        for (ConversationEntry entry : appended) {
            if (isStaleSummary(entry, attemptStart) || quotesChanged(entry, attemptStart)) {
                stale.add(entry.getId());
            }
        }
        if (basisLost) {
            // System prompt snapshots and context edits can hold copied words too.
            appended.stream()
                    .filter(entry -> entry.getKind() != ConversationEntry.Kind.USER)
                    .map(ConversationEntry::getId)
                    .forEach(stale::add);
        }
        redactWithCopies(stale);
        if (!appended.isEmpty()
                && entries.editedInPathSince(attempt.getWorkspaceId(), attempt.getConversationId(), attemptStart)) {
            // An edit erased words that the attempt may have read, and its reasoning can quote them. An edit leaves
            // no lost source in the basis, and a plain answer is no copy, so only this drop removes that reasoning.
            entries.dropReasoningInTreesOf(
                    appended.stream().map(ConversationEntry::getId).toArray(UUID[]::new));
        }
        return basisLost;
    }

    private boolean isStaleSummary(ConversationEntry entry, Instant attemptStart) {
        JsonNode payload = entry.getPayload();
        if (entry.getKind() != ConversationEntry.Kind.SUMMARY || payload == null) {
            return false;
        }
        // A summary that replaces none of its own entries still read the main conversation in a thread.
        JsonNode from = payload.path("fromSeq");
        JsonNode to = payload.path("toSeq");
        long fromSeq = from.isNumber() ? from.asLong() : Long.MAX_VALUE;
        long toSeq = to.isNumber() ? to.asLong() : Long.MIN_VALUE;
        return entries.countChangedSinceInCoverage(entry.getConversationId(), fromSeq, toSeq, attemptStart) > 0;
    }

    /**
     * Whether a {@code search_conversation} result quotes an erased message, which a search never returns, or a message
     * edited since the attempt started, whose earlier words the search may have read.
     */
    private boolean quotesChanged(ConversationEntry entry, Instant attemptStart) {
        List<UUID> quoted = quotedEntryIds(entry);
        return !quoted.isEmpty()
                && entries.countRedactedOrEditedSince(entry.getWorkspaceId(), quoted.toArray(UUID[]::new), attemptStart)
                        > 0;
    }

    /** The messages a {@code search_conversation} result quotes: the entry id of each hit. */
    private List<UUID> quotedEntryIds(ConversationEntry entry) {
        JsonNode payload = entry.getPayload();
        if (entry.getKind() != ConversationEntry.Kind.TOOL_RESULT
                || payload == null
                || !SEARCH_CONVERSATION.equals(
                        payload.path("message").path("toolName").asString(""))) {
            return List.of();
        }
        List<UUID> quoted = new ArrayList<>();
        for (JsonNode block : payload.path("message").path("content")) {
            if (!block.path("text").isString()) {
                continue;
            }
            try {
                for (JsonNode hit :
                        mapper.readTree(block.path("text").asString()).path("hits")) {
                    quoted.add(UUID.fromString(hit.path("entryId").asString("")));
                }
            } catch (JacksonException | IllegalArgumentException notHits) {
                // A refused search answers with an error text, which quotes nothing.
            }
        }
        return quoted;
    }
}
