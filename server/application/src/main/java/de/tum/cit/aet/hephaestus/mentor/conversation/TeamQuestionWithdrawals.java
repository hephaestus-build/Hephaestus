package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.redaction.TeamRedactionLock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Applies a recorded withdrawal of a member's question after a restore. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamQuestionWithdrawals {

    private final TeamPlaceRepository store;
    private final TeamRedactionLock redaction;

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
        redaction.take(TeamRedactionLock.Taker.TEAM_QUESTION_WITHDRAWAL);
        return store.emptyMemberMessage(workspaceId, question.teamId(), messageId, question.authorAccountId()) == 1;
    }
}
