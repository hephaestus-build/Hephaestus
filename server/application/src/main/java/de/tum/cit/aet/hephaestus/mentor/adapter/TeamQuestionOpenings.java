package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestionAnswers;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorIntake;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamQuestionRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Takes a member's question in a team review's discussion for the mentor's answer (RV3b4). The intake opens its
 * request ({@link MentorIntake#openTeamQuestion}), which keeps the port's order under the team's owner row; the team's
 * runtime stops it when the asker takes the question back ({@link MentorTeamAttempts#withdraw}).
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class TeamQuestionOpenings implements TeamQuestionAnswers {
    private final MentorIntake intake;
    private final MentorTeamAttempts attempts;
    private final MentorTeamQuestionRepository questions;
    private final OwnerScope owners;
    private final Clock clock;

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

    /**
     * Binds the team in the caller's transaction, so its request rows open. It takes no lock: an entry that shows
     * {@link AnswerState#WAITING} can end right after the read.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, AnswerState> states(long workspaceId, UUID teamId, Collection<UUID> messageIds) {
        if (messageIds.isEmpty()) return Map.of();
        owners.ofTeamJob(workspaceId, teamId);
        var messages = messageIds.stream().map(UUID::toString).collect(Collectors.toSet());
        return questions.unanswered(workspaceId, teamId, messages, clock.instant()).stream()
                .collect(Collectors.toUnmodifiableMap(
                        row -> UUID.fromString(row.getMessage()),
                        row -> row.getLive() ? AnswerState.WAITING : AnswerState.NOT_ANSWERED));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void withdraw(long workspaceId, UUID teamId, UUID messageId, long askerId) {
        attempts.withdraw(new ReviewScope.Team(workspaceId, teamId), messageId, askerId);
    }
}
