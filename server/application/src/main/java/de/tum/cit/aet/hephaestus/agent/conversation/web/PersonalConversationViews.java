package de.tum.cit.aet.hephaestus.agent.conversation.web;

import de.tum.cit.aet.hephaestus.conversation.ConversationAnswerUseDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalConversationQuery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Maps the mentor store to the conversation wire shared by both mounts. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonalConversationViews {

    private final PersonalConversationQuery rows;
    private final ConversationCapabilities capabilities;

    /** The hub uses the stream's owner binding and rechecks its stamp at handoff. */
    ConversationDTO snapshot(long account) {
        boolean canAsk = capabilities.canAsk(null);
        boolean canDeleteConversation = capabilities.canDeleteConversation(null);
        long scopeEpoch = rows.scopeEpoch(account);
        return rows.place(account)
                .map(place -> new ConversationDTO(
                        place.id(),
                        place.latestSeq(),
                        scopeEpoch,
                        canAsk,
                        canDeleteConversation,
                        rows.activeTurns(account, place.id()).stream()
                                .map(turn -> turn(turn, scopeEpoch))
                                .toList(),
                        List.of(),
                        place.lastAnswerAt(),
                        null))
                .orElseGet(() -> ConversationDTO.emptyAt(scopeEpoch, canAsk, canDeleteConversation));
    }

    /** The generation that a deletion returns, read in the deleting transaction. */
    long scopeEpoch(long account) {
        return rows.scopeEpoch(account);
    }

    CursorPageDTO<ConversationEntryDTO> entries(long account, @Nullable String cursor, int requested) {
        long before = ConversationTimeline.seqBefore(cursor);
        int size = Math.clamp(requested, 1, ConversationTimeline.MAX_PAGE);
        var messages = rows.messages(account, before, size + 1);
        var page = messages.subList(0, Math.min(size, messages.size()));
        String nextCursor =
                messages.size() > size ? Long.toString(page.getLast().seq()) : null;
        return new CursorPageDTO<>(
                page.reversed().stream().map(PersonalConversationViews::entry).toList(), nextCursor);
    }

    Optional<ConversationTurnDTO> liveTurn(long account, UUID id) {
        long scopeEpoch = rows.scopeEpoch(account);
        return rows.turn(account, id).map(turn -> turn(turn, scopeEpoch));
    }

    Optional<ConversationEntryDTO> liveEntry(long account, UUID id, boolean answer) {
        return rows.messagesForTurn(account, id).stream()
                .filter(message -> message.answer() == answer)
                .findFirst()
                .map(PersonalConversationViews::entry);
    }

    static ConversationTurnDTO turn(PersonalConversationQuery.Turn request, long scopeEpoch) {
        var status = status(request);
        return new ConversationTurnDTO(
                request.id(),
                request.placeId(),
                null,
                request.clientEventId(),
                status,
                null,
                request.attempt(),
                scopeEpoch,
                ConversationTurn.Surface.APP,
                status == ConversationTurn.Status.RUNNING ? ConversationTurn.Phase.STARTING : null,
                request.maxAttempts(),
                null,
                error(request),
                switch (request.status()) {
                    case START_WAIT_EXPIRED -> ConversationTurn.FailureReason.START_WAIT_EXPIRED;
                    case ATTEMPTS_EXHAUSTED -> ConversationTurn.FailureReason.ATTEMPTS_EXHAUSTED;
                    case FAILED -> ConversationTurn.FailureReason.UNKNOWN;
                    default -> null;
                },
                request.openedAt(),
                request.settledAt());
    }

    private static ConversationTurn.Status status(PersonalConversationQuery.Turn request) {
        return switch (request.status()) {
            case QUEUED -> ConversationTurn.Status.QUEUED;
            case RUNNING -> ConversationTurn.Status.RUNNING;
            case ANSWERED -> ConversationTurn.Status.DONE;
            case STOPPED -> ConversationTurn.Status.STOPPED;
            case START_WAIT_EXPIRED, ATTEMPTS_EXHAUSTED, FAILED -> ConversationTurn.Status.FAILED;
        };
    }

    private static @Nullable String error(PersonalConversationQuery.Turn request) {
        return switch (request.status()) {
            case START_WAIT_EXPIRED -> "Hephaestus waited too long to start. Try again.";
            case ATTEMPTS_EXHAUSTED, FAILED -> "Hephaestus could not finish this reply. Try again.";
            default -> null;
        };
    }

    static ConversationEntryDTO entry(PersonalConversationQuery.Message message) {
        var turn = message.turn();
        boolean answer = message.answer();
        return new ConversationEntryDTO(
                message.id(),
                message.placeId(),
                null,
                message.seq(),
                answer ? ConversationEntryDTO.Kind.ANSWER : ConversationEntryDTO.Kind.USER,
                ConversationEntry.Surface.APP,
                message.text(),
                answer ? null : turn.clientEventId(),
                answer ? null : message.pageContext(),
                turn.id(),
                answer ? null : status(turn),
                answer ? null : error(turn),
                message.createdAt(),
                null,
                null,
                false,
                null,
                List.of(),
                null,
                null,
                answer ? ConversationAnswerUseDTO.unrecorded(false, message.pageContext() != null, List.of()) : null);
    }
}
