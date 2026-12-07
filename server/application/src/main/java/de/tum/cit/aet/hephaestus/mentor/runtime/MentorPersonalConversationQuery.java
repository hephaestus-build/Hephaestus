package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalConversationQuery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorPersonalConversationQuery implements PersonalConversationQuery {

    private final MentorPersonalConversationRepository rows;
    private final MentorAccountAppPlaces accountPlaces;

    @Override
    public long scopeEpoch(long account) {
        return rows.scopeEpoch(account);
    }

    @Override
    public Optional<Place> place(long account) {
        return rows.place(account, accountPlaces.visible(account))
                .map(row -> new Place(row.getId(), row.getLatestSeq(), row.getLastAnswerAt()));
    }

    @Override
    public List<Turn> activeTurns(long account, UUID place) {
        return rows.activeTurns(account, accountPlaces.visible(account), place).stream()
                .map(MentorPersonalConversationQuery::readTurn)
                .toList();
    }

    @Override
    public Optional<Turn> turn(long account, UUID request) {
        return rows.turn(account, accountPlaces.visible(account), request)
                .map(MentorPersonalConversationQuery::readTurn);
    }

    @Override
    public List<Message> messages(long account, long before, int limit) {
        return rows.messages(account, accountPlaces.visible(account), before, limit).stream()
                .map(MentorPersonalConversationQuery::readMessage)
                .toList();
    }

    @Override
    public List<Message> messagesForTurn(long account, UUID request) {
        return rows.messagesForTurn(account, accountPlaces.visible(account), request).stream()
                .map(MentorPersonalConversationQuery::readMessage)
                .toList();
    }

    private static Message readMessage(MentorPersonalConversationRepository.MessageRow row) {
        return new Message(
                row.getMessageId(),
                row.getPlaceId(),
                row.getSeq(),
                MentorMessage.Kind.ANSWER.name().equals(row.getKind()),
                row.getText(),
                row.getPageContext(),
                row.getCreatedAt(),
                readTurn(row));
    }

    private static Turn readTurn(MentorPersonalConversationRepository.TurnRow row) {
        int claims = row.getClaims();
        var state = MentorRequest.State.valueOf(row.getRequestState());
        @Nullable String reason = row.getEndReason();
        Status status = switch (state) {
            case OPEN, RUNNING -> row.getRunning() ? Status.RUNNING : Status.QUEUED;
            case ANSWERED -> Status.ANSWERED;
            case STOPPED -> Status.STOPPED;
            case EXPIRED ->
                claims == 0 && MentorRequest.EndReason.DEADLINE_PASSED.name().equals(reason)
                        ? Status.START_WAIT_EXPIRED
                        : Status.FAILED;
            case FAILED -> {
                if (MentorRequest.EndReason.ATTEMPTS_EXHAUSTED.name().equals(reason)) yield Status.ATTEMPTS_EXHAUSTED;
                if (claims == 0 && MentorRequest.EndReason.TIMED_OUT.name().equals(reason)) {
                    yield Status.START_WAIT_EXPIRED;
                }
                yield Status.FAILED;
            }
            case CONTINUED, SUPERSEDED -> Status.FAILED;
        };
        return new Turn(
                row.getTurnId(),
                row.getPlaceId(),
                row.getClientEventId(),
                status,
                claims,
                MentorAttempt.MAX_CLAIMS,
                row.getOpenedAt(),
                row.getSettledAt());
    }
}
