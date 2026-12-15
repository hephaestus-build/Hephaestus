package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamQuestionAnswers;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorIntake;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Takes a member's question in a team review's discussion for the mentor's answer (RV3b4). The intake opens its
 * request ({@link MentorIntake#openTeamQuestion}), which keeps the port's order under the team's owner row.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamQuestionOpenings implements TeamQuestionAnswers {
    private final MentorIntake intake;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Opening open(Question question) {
        return switch (intake.openTeamQuestion(
                new ReviewScope.Team(question.workspaceId(), question.teamId()),
                question.reviewId(),
                question.threadId(),
                question.messageId(),
                question.askerId())) {
            case OPENED -> Opening.OPENED;
            case REFUSED -> Opening.REFUSED;
            case TOO_MANY -> Opening.TOO_MANY;
        };
    }
}
