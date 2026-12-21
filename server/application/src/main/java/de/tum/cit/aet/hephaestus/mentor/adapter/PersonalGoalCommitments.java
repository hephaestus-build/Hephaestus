package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.accounts.spi.KeptGoals;
import de.tum.cit.aet.hephaestus.mentor.spi.AttemptBasisWrites;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisEdgeRef;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.CommitmentItem;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalCommitments;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceRef;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The person's goal in their own words: the one commitment that a question outside a workspace reads. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonalGoalCommitments implements PersonalCommitments {
    private final KeptGoals goals;
    private final AttemptBasisWrites basis;
    private final Clock clock;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<CommitmentItem> forTurn(long accountId, UUID attemptId) {
        return goals.current(accountId)
                .map(goal -> {
                    String id = goal.id().toString();
                    String revision = Long.toString(goal.revision());
                    basis.record(
                            accountId,
                            attemptId,
                            List.of(new BasisEdgeRef(BasisKind.GOAL, id, revision, clock.instant())));
                    var ref = new SourceRef("goal", id, revision, new SourceScope.Account(accountId));
                    return List.of(new CommitmentItem(ref, goal.words(), true));
                })
                .orElseGet(List::of);
    }
}
