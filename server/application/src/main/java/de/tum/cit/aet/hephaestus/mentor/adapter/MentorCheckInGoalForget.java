package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.core.auth.spi.PersonalGoalForgetContributor;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckInRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A goal Forget deletes the check-ins about the goal, and their occurrences go with them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class MentorCheckInGoalForget implements PersonalGoalForgetContributor {
    private final MentorCheckInRepository checkIns;

    @Override
    public void goalForgotten(long accountId, UUID goalId) {
        checkIns.deleteAboutGoal(accountId, goalId);
    }
}
