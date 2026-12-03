package de.tum.cit.aet.hephaestus.agent.conversation.web;

import de.tum.cit.aet.hephaestus.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.Capture;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

/** Admission to the caller's personal app place. All lookups run under the transaction's bound owner. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonalConversationAccess {

    private static final String BUSY_DETAIL = "Hephaestus is busy with this conversation. Try again in a moment.";

    private final MentorAuthorization authorization;
    private final PersonalConversationViews views;
    private final AppQuestions questions;

    static Audience audience(long account) {
        return new Audience(Transport.APP, null, "conversation:personal:" + account, null);
    }

    ScopeStamp admitRead(long account) {
        return requireCapture(account, authorization.captureApp(account, audience(account), null));
    }

    static ScopeStamp requireCapture(long account, Capture capture) {
        return switch (capture) {
            case Capture.Busy _ -> throw busy(null);
            case Capture.Refused _ -> throw notFound();
            case Capture.Stamped(var stamp) -> {
                if (stamp.accountId() != account || !(stamp.authority() instanceof AuthorityScope.Personal)) {
                    throw notFound();
                }
                yield stamp;
            }
        };
    }

    static ConversationTurnDTO requireTurn(Optional<ConversationTurnDTO> turn) {
        return turn.orElseThrow(PersonalConversationAccess::notFound);
    }

    ConversationDTO conversation(long account) {
        admitRead(account);
        return views.snapshot(account);
    }

    CursorPageDTO<ConversationEntryDTO> entries(long account, @Nullable String cursor, int requested) {
        admitRead(account);
        return views.entries(account, cursor, requested);
    }

    ConversationTurnDTO turn(long account, UUID id) {
        admitRead(account);
        return requireTurn(views.liveTurn(account, id));
    }

    ConversationTurnDTO stop(long account, UUID id) {
        try {
            if (!questions.stopPersonal(account, id)) throw notFound();
            return requireTurn(views.liveTurn(account, id));
        } catch (RuntimeException failure) {
            if (NestedExceptionUtils.getMostSpecificCause(failure) instanceof SQLException sql
                    && "55P03".equals(sql.getSQLState())) throw busy(failure);
            throw failure;
        }
    }

    private static ErrorResponseException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static ErrorResponseException busy(@Nullable Throwable cause) {
        HttpStatus status = HttpStatus.SERVICE_UNAVAILABLE;
        var problem = ProblemType.CONVERSATION_BUSY.problem(status, "Conversation busy", BUSY_DETAIL);
        var failure = new ErrorResponseException(status, problem, cause);
        failure.getHeaders().set(HttpHeaders.RETRY_AFTER, "2");
        return failure;
    }
}
