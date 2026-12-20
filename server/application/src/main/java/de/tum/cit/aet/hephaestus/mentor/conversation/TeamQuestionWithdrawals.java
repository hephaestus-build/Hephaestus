package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestionAnswers;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.redaction.TeamRedactionLock;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A member takes back their own question in a team review's discussion. Its words and its name go for good, also after
 * a restore of an older backup: the withdrawal is a privacy fact that recovery applies again.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamQuestionWithdrawals {

    private static final Logger log = LoggerFactory.getLogger(TeamQuestionWithdrawals.class);

    private final ObjectProvider<TeamQuestionAnswers> answering;
    private final TeamDiscussionRepository discussions;
    private final TeamPlaceRepository store;
    private final ContentAudienceGuard guard;
    private final ProjectTeams teams;
    private final WorkspaceLocks workspaceLocks;
    private final PersonDataWriteFence writes;
    private final TeamRedactionLock redaction;
    private final PrivacyJournal journal;

    /**
     * Takes back the asker's own question. Its words and its name go, the answer that rests on it loses its content, and
     * a request that still answers it ends. This works for a current member also while team mentoring is off or the
     * submitted version has ended, because the words are the member's own. A repeat for a question that is empty
     * already answers as the first request did.
     *
     * <p>Locks, in this order: the workspace, the asker's account, what the answering module takes, the team's key, the
     * asker's member row, the team, the team redaction lock and the message. It takes no thread lock, because a post takes
     * the thread before the redaction lock.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void withdraw(long workspaceId, UUID reviewId, UUID messageId, long asker) {
        if (!workspaceLocks.holdActive(workspaceId)
                || !writes.holdForAccountRecordWrite(asker)
                || !guard.inAudienceForOwnWords(workspaceId, reviewId, asker)) throw notFound(reviewId);
        var thread = discussions.findThread(workspaceId, reviewId).orElseThrow(() -> notFound(reviewId));
        // The account tells a repeat by the author apart from a request by anyone else.
        var fact = Map.<String, Object>of("workspaceId", workspaceId, "entryId", messageId, "accountId", asker);
        if (!store.existsMemberMessage(workspaceId, thread.id(), messageId, asker)) {
            repeat(workspaceId, reviewId, thread.id(), messageId, fact);
            return;
        }
        answering.ifAvailable(answers -> answers.withdraw(workspaceId, thread.teamId(), messageId, asker));
        if (!teams.lockCurrentMember(workspaceId, thread.teamId(), asker)) throw notFound(reviewId);
        redaction.take(TeamRedactionLock.Taker.TEAM_QUESTION_WITHDRAWAL);
        // A second withdrawal by the author beside this one can have emptied the question while this one waited. This
        // statement sees what that one committed, so it answers as a repeat.
        if (store.emptyMemberMessage(workspaceId, thread.teamId(), messageId, asker) == 0) {
            repeat(workspaceId, reviewId, thread.id(), messageId, fact);
            return;
        }
        // A member's own words, taken back as a conversation message is deleted: recovery treats both alike.
        journal.record(PrivacyJournalKind.ENTRY_DELETED, fact);
        // The keys are literals, as for a deleted conversation message; they hold ids, never words.
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "conversation.message_deleted")
                .addKeyValue("workspace.id", workspaceId)
                .addKeyValue("conversation.entry.id", messageId)
                .log("A team member took back their question"));
    }

    /**
     * Empties again, after a restore, a question that its author had taken back. It needs no member, team or review: the
     * journal recorded the author's withdrawal, and recovery runs before anyone reads.
     *
     * @return whether it emptied a question: false when the restore has no such question in the workspace, or holds it
     *     empty already
     */
    @Transactional
    public boolean withdrawAgain(long workspaceId, UUID messageId) {
        var question = store.findAuthoredQuestion(workspaceId, messageId).orElse(null);
        if (question == null) return false;
        answering.ifAvailable(
                answers -> answers.withdraw(workspaceId, question.teamId(), messageId, question.authorAccountId()));
        redaction.take(TeamRedactionLock.Taker.TEAM_QUESTION_WITHDRAWAL);
        return store.emptyMemberMessage(workspaceId, question.teamId(), messageId, question.authorAccountId()) == 1;
    }

    /**
     * A repeat by the author, also one after a 503 while the recovery record waited, confirms that record and answers
     * as the first request did. Anyone else, and a question without the author's record, learns nothing about it.
     */
    private void repeat(long workspaceId, UUID reviewId, UUID threadId, UUID messageId, Map<String, Object> fact) {
        if (!store.existsEmptyMemberMessage(workspaceId, threadId, messageId)
                || !journal.confirmIfRecorded(null, PrivacyJournalKind.ENTRY_DELETED, fact)) throw notFound(reviewId);
    }

    private static EntityNotFoundException notFound(UUID reviewId) {
        return new EntityNotFoundException("Review", reviewId.toString());
    }
}
