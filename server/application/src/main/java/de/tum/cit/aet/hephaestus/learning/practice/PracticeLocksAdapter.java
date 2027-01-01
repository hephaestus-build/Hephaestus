package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.contract.PracticeLocks;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class PracticeLocksAdapter implements PracticeLocks {
    private final PracticeHoldRepository practices;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<HeldPractice> holdInUse(long workspaceId, long practiceId) {
        return practices.holdInUse(workspaceId, practiceId);
    }
}
