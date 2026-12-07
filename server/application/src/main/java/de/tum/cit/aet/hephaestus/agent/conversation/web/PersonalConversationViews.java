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

    static final long SCOPE_EPOCH = 0;

    private final PersonalConversationQuery rows;
    private final ConversationCapabilities capabilities;

    /** The hub uses the stream's owner binding and rechecks its stamp at handoff. */
    ConversationDTO snapshot(long account) {
        boolean canAsk = capabilities.canAsk(null);
        boolean canDeleteConversation = capabilities.canDeleteConversation(null);
        return rows.place(account)
                .map(place -> new ConversationDTO(
                        place.id(),
                        place.latestSeq(),
                        SCOPE_EPOCH,
                        canAsk,
                        canDeleteConversation,
                        rows.activeTurns(account, place.id()).stream()
                                .map(PersonalConversationViews::turn)
                                .toList(),
                        List.of(),
                        place.lastAnswerAt(),
                        null))
                .orElseGet(() -> ConversationDTO.emptyAt(SCOPE_EPOCH, canAsk, canDeleteConversation));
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
        return rows.turn(account, id).map(PersonalConversationViews::turn);
    }

    Optional<ConversationEntryDTO> liveEntry(long account, UUID id, boolean answer) {
        return rows.messagesForTurn(account, id).stream()
                .filter(message -> message.answer() == answer)
                .findFirst()
                .map(PersonalConversationViews::entry);
    }

    static ConversationTurnDTO turn(PersonalConversationQuery.Turn request) {
        var status = switch (request.status()) {
            case QUEUED -> ConversationTurn.Status.QUEUED;
            case RUNNING -> ConversationTurn.Status.RUNNING;
            case ANSWERED -> ConversationTurn.Status.DONE;
            case STOPPED -> ConversationTurn.Status.STOPPED;
            case START_WAIT_EXPIRED, ATTEMPTS_EXHAUSTED, FAILED -> ConversationTurn.Status.FAILED;
        };
        var failure = switch (request.status()) {
            case START_WAIT_EXPIRED -> ConversationTurn.FailureReason.START_WAIT_EXPIRED;
            case ATTEMPTS_EXHAUSTED -> ConversationTurn.FailureReason.ATTEMPTS_EXHAUSTED;
            case FAILED -> ConversationTurn.FailureReason.UNKNOWN;
            default -> null;
        };
        String error = switch (request.status()) {
            case START_WAIT_EXPIRED -> "Hephaestus waited too long to start. Try again.";
            case ATTEMPTS_EXHAUSTED, FAILED -> "Hephaestus could not finish this reply. Try again.";
            default -> null;
        };
        return new ConversationTurnDTO(
                request.id(),
                request.placeId(),
                null,
                request.clientEventId(),
                status,
                null,
                request.attempt(),
                SCOPE_EPOCH,
                ConversationTurn.Surface.APP,
                status == ConversationTurn.Status.RUNNING ? ConversationTurn.Phase.STARTING : null,
                request.maxAttempts(),
                null,
                error,
                failure,
                request.openedAt(),
                request.settledAt());
    }

    static ConversationEntryDTO entry(PersonalConversationQuery.Message message) {
        var turn = turn(message.turn());
        boolean answer = message.answer();
        return new ConversationEntryDTO(
                message.id(),
                message.placeId(),
                null,
                message.seq(),
                answer ? ConversationEntryDTO.Kind.ANSWER : ConversationEntryDTO.Kind.USER,
                ConversationEntry.Surface.APP,
                message.text(),
                answer ? null : turn.requestId(),
                answer ? null : message.pageContext(),
                turn.id(),
                answer ? null : turn.status(),
                answer ? null : turn.error(),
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
