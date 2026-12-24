package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.memory.GoalForAnswer;
import de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The person's saved goal for a turn in the app, when they saved it for the turn's workspace. */
@Component
@ConditionalOnAgentRuntime
@Profile(ConversationTurnConfiguration.PROFILES)
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class TurnGoal {

    private final OwnerScope owners;
    private final PersonalGoals goals;

    /** It binds the turn's person as the owner of the rows for the rest of the transaction. */
    @Transactional(readOnly = true)
    public Optional<GoalForAnswer> of(TurnAttempt turn) {
        owners.ofJob(turn.accountId());
        return goals.goalForAnswer(turn.accountId(), turn.workspaceId());
    }
}
