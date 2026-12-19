package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.conversation.TeamPlaceRepository.NewMemberMessage;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.AskTeamQuestionRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamAuthorDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamMemberPartDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestionAnswers;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestionAnswers.Opening;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewContentAvailability;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * A member's question to Hephaestus in the discussion of a team review (ADR 0165). The question is stored only together
 * with the request that answers it, so no member writes to a mentor that never answers. Only a current member of the
 * team asks: everyone else, an unknown review, a review that no longer reads and a server without an answer all get one
 * answer, the one for an unknown review. The model is never called here.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamQuestionService {

    private static final Logger log = LoggerFactory.getLogger(TeamQuestionService.class);

    private static final String TOO_MANY_QUESTIONS =
            "Hephaestus has not answered your earlier questions yet. Ask again when it has answered one.";

    private final ObjectProvider<TeamQuestionAnswers> answering;
    private final TeamDiscussionRepository discussions;
    private final TeamPlaceRepository store;
    private final ContentAudienceGuard guard;
    private final ReviewContentAvailability reviewContent;
    private final ReviewWriteGuard reviewWrites;
    private final TeamAiPermission teamAi;
    private final ProjectTeams teams;
    private final WorkspaceLocks workspaceLocks;
    private final PersonDataWriteFence writes;
    private final AccountDirectory accounts;
    private final PrivacyJournal journal;

    /**
     * Stores the question once for each request key, and answers a repeat with the stored one. A key that names another
     * question of the discussion, or one that an erasure emptied, gets the one refusal.
     *
     * <p>Locks, in this order: the workspace, the asker's account, what the answering module takes, the team's key, the asker's
     * member row, the team, the reviewed version, and the thread last. An erasure, a leave, a removal of the team and a
     * withdrawal of the version wait for this, or came first and are read here.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TeamEntryDTO ask(long workspaceId, UUID reviewId, long asker, AskTeamQuestionRequestDTO request) {
        var answers = answering.getIfAvailable();
        if (answers == null) throw notFound(reviewId);
        boolean admitted = workspaceLocks.holdActive(workspaceId)
                && writes.holdForAccountRecordWrite(asker)
                && teamAi.permitsTeamWork(workspaceId)
                && guard.mayReadReview(workspaceId, reviewId, asker)
                && reviewContent.available(workspaceId, reviewId);
        if (!admitted) throw notFound(reviewId);
        var thread = discussions.findThread(workspaceId, reviewId).orElseThrow(() -> notFound(reviewId));
        UUID messageId = messageId(thread.id(), request.requestKey());
        var stored = store.findMemberMessage(workspaceId, messageId);
        if (stored.isEmpty()) {
            // A restore of an older backup can lack a question that its author took back later; the journal keeps it.
            if (journal.confirmIfRecorded(
                    null, PrivacyJournalKind.ENTRY_DELETED, Map.of("workspaceId", workspaceId, "entryId", messageId)))
                throw notFound(reviewId);
            var question = new TeamQuestionAnswers.Question(
                    workspaceId, thread.teamId(), reviewId, thread.id(), messageId, asker);
            var opening = answers.open(question);
            if (opening == Opening.REFUSED
                    || !teams.lockCurrentMember(workspaceId, thread.teamId(), asker)
                    || reviewWrites.holdsEndedVersion(workspaceId, reviewId)) throw notFound(reviewId);
            if (opening == Opening.TOO_MANY)
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, TOO_MANY_QUESTIONS);
            if (store.lockThread(workspaceId, thread.teamId(), reviewId).isEmpty()) throw notFound(reviewId);
            // While this call waited for the thread, a repeat can have stored the question, and the expiry date of the
            // version can have passed, which no lock stops.
            if (!reviewContent.available(workspaceId, reviewId)) throw notFound(reviewId);
            stored = store.findMemberMessage(workspaceId, messageId);
            if (stored.isEmpty()) {
                long seq = store.advance(workspaceId, thread.id()).orElseThrow();
                store.insertMemberMessage(new NewMemberMessage(
                        messageId, workspaceId, thread.teamId(), thread.id(), seq, asker, request.text()));
                stored = store.findMemberMessage(workspaceId, messageId);
                log.info(
                        "team.question: stored a question: workspaceId={}, teamId={}, messageId={}",
                        workspaceId,
                        thread.teamId(),
                        messageId);
            }
        }
        var message = stored.filter(found -> Long.valueOf(asker).equals(found.authorAccountId())
                        && request.text().equals(found.body()))
                .orElseThrow(() -> notFound(reviewId));
        var answerState =
                answers.states(workspaceId, thread.teamId(), List.of(messageId)).get(messageId);
        return entry(message, asker, answerState);
    }

    /** The same key in the same discussion names the same message, so a repeat finds it and its request. */
    private static UUID messageId(UUID threadId, UUID requestKey) {
        return UUID.nameUUIDFromBytes((threadId + ":" + requestKey).getBytes(StandardCharsets.UTF_8));
    }

    private TeamEntryDTO entry(
            TeamPlaceRepository.MemberMessage message,
            long asker,
            TeamQuestionAnswers.@Nullable AnswerState answerState) {
        var name = accounts.find(asker)
                .map(AccountDirectory.AccountView::displayName)
                .orElse(null);
        return new TeamEntryDTO(
                message.id(),
                message.seq(),
                TeamMessageKind.MEMBER,
                message.createdAt(),
                new TeamMemberPartDTO(new TeamAuthorDTO(asker, name, true, false), message.body(), false, answerState),
                null);
    }

    private static EntityNotFoundException notFound(UUID reviewId) {
        return new EntityNotFoundException("Review", reviewId.toString());
    }
}
