package de.tum.cit.aet.hephaestus.agent.conversation.web;

import static de.tum.cit.aet.hephaestus.agent.conversation.web.ConversationBusy.busy;
import static de.tum.cit.aet.hephaestus.agent.conversation.web.ConversationBusy.orBusy;

import de.tum.cit.aet.hephaestus.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationRejectedException;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions.Ask;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions.Question;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.Capture;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalReadiness;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

/** Admission to the caller's account app history. All lookups run under the transaction's bound owner. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonalConversationAccess {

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
        return orBusy(() -> {
            if (!questions.stopPersonal(account, id)) throw notFound();
            return requireTurn(views.liveTurn(account, id));
        });
    }

    /**
     * Stores the question and opens its request, or says why not. The personal conversation takes no anchors and has
     * no threads in 1.0; a thread parent is refused by the intake, which owns that rule for both mounts.
     */
    ConversationSubmissionDTO submit(long account, ConversationTurnRequestDTO request) {
        if (request.anchors() != null && !request.anchors().isEmpty()) {
            throw rejected(ConversationRejectedException.Reason.ANCHOR_UNAVAILABLE);
        }
        Ask ask = orBusy(() -> questions.ask(new Question(
                account, null, request.requestId(), request.text(), request.parentEntryId(), request.pageContext())));
        return switch (ask) {
            case Ask.Asked(UUID requestId, var _, var _, var _) ->
                new ConversationSubmissionDTO(
                        requireTurn(views.liveTurn(account, requestId)),
                        views.liveEntry(account, requestId, false).orElseThrow(PersonalConversationAccess::notFound));
            case Ask.Refused(PersonalReadiness reason) -> throw refused(reason);
            case Ask.Rejected(AppQuestions.Rejection reason) -> throw rejected(rejection(reason));
            case Ask.Unavailable _ -> throw notFound();
            case Ask.Busy _ -> throw busy(null);
        };
    }

    /** Deletes the person's own question with what Hephaestus derived from it. Owning data needs no AI choice. */
    void deleteEntry(long account, UUID entryId) {
        if (!orBusy(() -> questions.delete(account, null, entryId))) throw notFound();
    }

    /** The generation of the person's own conversation, as the deleting transaction left it. */
    long scopeEpoch(long account) {
        return views.scopeEpoch(account);
    }

    /** Deletes the person's whole own conversation. Nothing to delete is no error, so a repeat answers the same. */
    void deleteConversation(long account) {
        orBusy(() -> questions.deleteConversation(account, null));
    }

    private static ConversationRejectedException.Reason rejection(AppQuestions.Rejection reason) {
        return switch (reason) {
            case REQUEST_ID_REUSED -> ConversationRejectedException.Reason.REQUEST_ID_REUSED;
            case NOT_A_THREAD_PARENT -> ConversationRejectedException.Reason.NOT_A_THREAD_PARENT;
            case PERSON_ERASED -> ConversationRejectedException.Reason.PERSON_ERASED;
        };
    }

    private static ErrorResponseException rejected(ConversationRejectedException.Reason reason) {
        HttpStatus status = HttpStatus.CONFLICT;
        return new ErrorResponseException(
                status,
                ProblemType.CONVERSATION_REJECTED.labelledProblem(status, "Conversation conflict", reason.label()),
                null);
    }

    /** The personal readiness codes of B10-B11-CONTRACT § 2.4. An account that cannot be served reads as missing. */
    private static ErrorResponseException refused(PersonalReadiness reason) {
        @Nullable
        String code = switch (reason) {
            case CHOOSE_AI -> "conversation.refused.choice-required";
            case AI_OFF -> "conversation.refused.no-ai";
            case CONFIRM_SCOPE -> "conversation.refused.confirm-scope";
            case NOT_SET_UP -> "conversation.refused.not-set-up";
            // No refusal carries READY.
            case PERSON_UNAVAILABLE, READY -> null;
        };
        if (code == null) return notFound();
        HttpStatus status = HttpStatus.CONFLICT;
        return new ErrorResponseException(
                status,
                ProblemType.CONVERSATION_REFUSED.labelledProblem(
                        status, "Hephaestus cannot reply", MentoringCopy.label(code)),
                null);
    }

    private static ErrorResponseException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
