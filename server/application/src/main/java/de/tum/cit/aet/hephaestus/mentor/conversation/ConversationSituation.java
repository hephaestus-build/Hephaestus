package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.SurfaceRemovals;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The situation a turn runs in, as text for the transient message the turn driver appends after the path on every
 * model request. It is never stored: it changes with every turn, so it sits after the cached prefix. It tells Hephaestus
 * the time, where the question was asked, how long the conversation was quiet, and what it cannot see in its own
 * path: for a thread, the parent and what the main conversation said since; for the main conversation, its open
 * threads.
 *
 * <p>A quoted excerpt is a source of the turn's attempt: {@link #render} binds each quoted entry to the attempt's
 * basis ({@link ConversationBasis}) in the transaction that reads it, under the shared lock of the main conversation
 * row. An erasure of the entry that commits after the render finds the attempt; one that commits before it leaves the
 * entry unquoted.
 */
@Component
@RequiredArgsConstructor
public class ConversationSituation {

    static final int MAX_THREADS = 10;
    private static final int EXCERPT_CHARS = 120;
    private static final int CLOSING_CHARS = 200;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    /**
     * The question that ends an answer when Hephaestus asks for the next try. The prompt gives this question in English
     * and German. In another language the turn has only the prompt's rule.
     */
    private static final Pattern ASKS_FOR_THEIR_WORDS = Pattern.compile(
            "(?:\\bhow would you (?:write|say|put) (?:it|that|this)(?: (?:to|at|in (?:the|that|your|a))\\b[^?\\n]*)?(?: now)?"
                    + "|\\bwie würdest du\\b(?=[^?\\n]*\\b(?:das|es)\\b)[^?\\n]*\\b(?:schreiben|sagen|formulieren))"
                    + "(?:, [^?\\n]*)?\\?[^\\p{L}\\p{N}]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /**
     * The prompt's "Words for somebody else" in short, beside the message that it is about. A next try can end with a
     * question for its reader, which looks like a question to Hephaestus. The prompt has the complete rule.
     */
    private static final String NEXT_TRY = """
            You asked for their next try. Their message is that try: the text for that person, word for word, not a \
            message to you. "You" in it is that person, and a question to "you" is for that person: do not answer or \
            decide it. Say how the text works for that person. It is for you only when it asks why you said something, \
            "How do I …?", for your view of the text or for an example, thanks you, or has nothing to do with the text. \
            When it hints that they may hurt themselves, only that counts.
            """;

    private static final List<ConversationEntry.Kind> MESSAGES = Arrays.stream(ConversationEntry.Kind.values())
            .filter(ConversationEntry.Kind::isMessage)
            .toList();
    private static final List<ConversationEntry.Kind> FROM_HEPHAESTUS = MESSAGES.stream()
            .filter(kind -> kind != ConversationEntry.Kind.USER)
            .toList();

    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final ConversationBasis basis;
    private final SurfaceRemovals removals;
    private final Clock clock;

    @Transactional
    public String render(long workspaceId, UUID turnId, ZoneId zone) {
        ConversationTurn turn = turns.findByIdAndWorkspaceId(turnId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("ConversationTurn", turnId.toString()));
        Conversation conversation = conversations
                .findByIdAndWorkspaceId(turn.getConversationId(), workspaceId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Conversation", turn.getConversationId().toString()));
        var _ = conversations
                .shareByIdAndWorkspaceId(conversation.rootId(), workspaceId)
                .orElseThrow();
        ConversationEntry question = entries.findStimulus(turn.getWorkspaceId(), turn.getId());
        Instant now = clock.instant();
        List<UUID> quoted = new ArrayList<>();

        StringBuilder text = new StringBuilder("<situation>\n");
        text.append("Now: ").append(at(now, zone)).append(".\n");
        text.append(
                switch (turn.getSurface()) {
                    case SLACK -> "The developer asked this in Slack. Your answer appears there.\n";
                    case APP -> "The developer asked this in the app. Your answer appears there.\n";
                    case SYSTEM ->
                        throw new IllegalStateException("A system turn belonged to the retired weekly digest");
                });
        if (turn.isWithFile()) {
            text.append("Their message also had a file, which you cannot read. ")
                    .append("Answer only the text. A line under your answer says that the file was not read.\n");
        }
        String page = turn.getPageContext();
        if (page != null && !page.isBlank()) {
            text.append("They asked from this page in Hephaestus: ")
                    .append(WHITESPACE.matcher(page).replaceAll(" ").strip())
                    .append(".\n");
        }
        Set<ConversationEntry.Surface> readable = readable(workspaceId, turn.getSurface());
        // A turn that reads one surface describes only that surface: "here" (ADR 0123 decision 4).
        String here = turn.getSurface().readsEverySurface() ? "" : " here";
        previousMessage(workspaceId, conversation, question, readable)
                .ifPresentOrElse(
                        previous -> {
                            text.append("Their conversation")
                                    .append(here)
                                    .append(" was quiet for ")
                                    .append(span(Duration.between(previous.getCreatedAt(), question.getCreatedAt())))
                                    .append(" before this message; the message before it is from ")
                                    .append(at(previous.getCreatedAt(), zone))
                                    .append(".\n");
                        },
                        () -> text.append("This is the first message of the conversation")
                                .append(here)
                                .append(".\n"));
        if (awaitsTheirWords(workspaceId, conversation, question, readable)) {
            text.append(NEXT_TRY);
        }
        if (conversation.isThread()) {
            thread(workspaceId, conversation, zone, turn.getSurface(), text, quoted);
        } else {
            openThreads(workspaceId, conversation, zone, turn.getSurface(), text, quoted);
        }
        UUID attemptBasis = turn.getBasisId();
        if (attemptBasis != null) {
            basis.bind(workspaceId, attemptBasis, quoted);
        }
        return text.append("</situation>").toString();
    }

    /**
     * Whether the last message from Hephaestus that the turn can read asked for their next try. A message of theirs whose
     * turn failed or was stopped before an answer text does not end that request: they often send the same try again.
     */
    private boolean awaitsTheirWords(
            long workspaceId,
            Conversation conversation,
            ConversationEntry question,
            Set<ConversationEntry.Surface> readable) {
        Optional<ConversationEntry> last = entries.findLastAnsweredOrRedacted(
                workspaceId, conversation.getId(), question.getSeq(), FROM_HEPHAESTUS, readable);
        UUID parent = conversation.getParentEntryId();
        if (last.isEmpty() && parent != null) {
            last = entries.findByIdAndWorkspaceId(parent, workspaceId)
                    .filter(entry -> readable.contains(entry.getSurface()));
        }
        return last.filter(entry -> !entry.isRedacted() && entry.getKind() == ConversationEntry.Kind.ANSWER)
                .filter(entry -> asksForTheirWords(entry.getText()))
                .isPresent();
    }

    static boolean asksForTheirWords(String answer) {
        return ASKS_FOR_THEIR_WORDS
                .matcher(answer.substring(Math.max(0, answer.length() - CLOSING_CHARS)))
                .find();
    }

    /**
     * The message before the question that the turn can read; a thread's first question follows the message it replies
     * to.
     */
    private Optional<ConversationEntry> previousMessage(
            long workspaceId,
            Conversation conversation,
            ConversationEntry question,
            Set<ConversationEntry.Surface> readable) {
        Optional<ConversationEntry> own = entries
                .findFirstByWorkspaceIdAndConversationIdAndSeqLessThanAndKindInAndSurfaceInAndRedactedAtIsNullOrderBySeqDesc(
                        workspaceId, conversation.getId(), question.getSeq(), MESSAGES, readable);
        UUID parent = conversation.getParentEntryId();
        if (own.isPresent() || parent == null) {
            return own;
        }
        return entries.findByIdAndWorkspaceId(parent, workspaceId)
                .filter(entry -> !entry.isRedacted() && readable.contains(entry.getSurface()));
    }

    private void thread(
            long workspaceId,
            Conversation thread,
            ZoneId zone,
            ConversationTurn.Surface surface,
            StringBuilder text,
            List<UUID> quoted) {
        UUID parentId = thread.getParentEntryId();
        if (parentId == null) {
            return;
        }
        var parents = entries.findModelAnchors(
                workspaceId, List.of(parentId), removals.removedAt(workspaceId).orElse(null));
        if (parents.isEmpty()) {
            text.append("This is a thread on a deleted message.\n");
            return;
        }
        var message = parents.getFirst();
        String anchor = message.getText();
        text.append("This is a thread on the message from ").append(at(message.getCreatedAt(), zone));
        if (anchor == null) {
            text.append(" (its words are not available)");
        } else {
            quoted.add(message.getId());
            text.append(": \"").append(excerpt(anchor)).append("\"");
        }
        text.append(".");
        // The thread can have opened on another surface; its time would show activity there (ADR 0123 decision 4).
        if (surface.readsEverySurface()) {
            text.append(" The thread opened ")
                    .append(at(thread.getCreatedAt(), zone))
                    .append(".");
        }
        text.append(" You see the main conversation only up to that message.\n");
        ConversationEntryRepository.MessageSpan since =
                entries.findMessageSpan(workspaceId, thread.rootId(), message.getSeq(), readable(workspaceId, surface));
        Instant newest = since.getNewest();
        if (since.getCount() == 0 || newest == null) {
            text.append("The main conversation has no newer message.\n");
        } else {
            text.append("The main conversation has ")
                    .append(since.getCount())
                    .append(since.getCount() == 1 ? " newer message" : " newer messages")
                    .append(", the newest from ")
                    .append(at(newest, zone))
                    .append(". Use search_conversation to read them.\n");
        }
    }

    /** The threads that show a message the turn can read. */
    private void openThreads(
            long workspaceId,
            Conversation main,
            ZoneId zone,
            ConversationTurn.Surface surface,
            StringBuilder text,
            List<UUID> quoted) {
        List<ConversationEntryRepository.ThreadSummary> threads = entries.findThreadSummariesOfMain(
                workspaceId,
                main.getId(),
                readable(workspaceId, surface).stream().map(Enum::name).toList(),
                surface.readsEverySurface(),
                MAX_THREADS + 1);
        if (threads.isEmpty()) {
            text.append(
                    surface.readsEverySurface()
                            ? "The conversation has no threads.\n"
                            : "The conversation has no threads here.\n");
            return;
        }
        List<ConversationEntryRepository.ThreadSummary> listed =
                threads.subList(0, Math.min(MAX_THREADS, threads.size()));
        Map<UUID, ConversationEntryRepository.ModelAnchor> parents = entries
                .findModelAnchors(
                        workspaceId,
                        listed.stream()
                                .map(ConversationEntryRepository.ThreadSummary::getParentEntryId)
                                .toList(),
                        removals.removedAt(workspaceId).orElse(null))
                .stream()
                .collect(Collectors.toMap(ConversationEntryRepository.ModelAnchor::getId, Function.identity()));
        text.append("Threads on messages of this conversation, latest activity first")
                .append(threads.size() > MAX_THREADS ? " (the " + MAX_THREADS + " latest)" : "")
                .append(". You do not see their messages; use search_conversation to read them:\n");
        for (ConversationEntryRepository.ThreadSummary thread : listed) {
            var parent = parents.get(thread.getParentEntryId());
            long messages = thread.getReplies();
            text.append("- On ");
            String anchor = parent == null ? null : parent.getText();
            if (parent != null && anchor != null) {
                quoted.add(parent.getId());
                text.append("\"")
                        .append(excerpt(anchor))
                        .append("\" (")
                        .append(at(parent.getCreatedAt(), zone))
                        .append(")");
            } else {
                text.append(parent == null ? "a deleted message" : "a message whose words are not available");
            }
            text.append(": ").append(messages).append(messages == 1 ? " message" : " messages");
            Instant lastReply = thread.getLastReplyAt();
            if (lastReply != null) {
                text.append(", the newest from ").append(at(lastReply, zone));
            }
            text.append(".\n");
        }
    }

    /** The surfaces that the turn reads now: only Hephaestus while the data of a removed tool waits for its erasure. */
    private Set<ConversationEntry.Surface> readable(long workspaceId, ConversationTurn.Surface surface) {
        if (removals.removedAt(workspaceId).isEmpty()) return surface.readable();
        return surface.readable().stream()
                .filter(ConversationEntry.Surface::isOwn)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static String at(Instant instant, ZoneId zone) {
        return ConversationContextPathBuilder.time(instant, zone);
    }

    private static String excerpt(String text) {
        String flat = WHITESPACE.matcher(text).replaceAll(" ").strip();
        return flat.length() <= EXCERPT_CHARS ? flat : flat.substring(0, EXCERPT_CHARS - 1) + "…";
    }

    /** A gap in the largest unit that fits it. */
    static String span(Duration gap) {
        long days = gap.toDays();
        if (days >= 1) {
            return days == 1 ? "1 day" : days + " days";
        }
        long hours = gap.toHours();
        if (hours >= 1) {
            return hours == 1 ? "1 hour" : hours + " hours";
        }
        long minutes = Math.max(0, gap.toMinutes());
        return minutes == 1 ? "1 minute" : minutes + " minutes";
    }
}
