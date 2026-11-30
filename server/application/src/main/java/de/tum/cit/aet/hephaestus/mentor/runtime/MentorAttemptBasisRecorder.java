package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one writer of what an attempt read: its basis row, once, and its edges after any it already has, in order. Both
 * take the attempt's owner from the attempt row. It runs in the read's transaction, which holds the owner's write fence
 * and the attempt.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorAttemptBasisRecorder {
    private final MentorAttemptBasisRepository rows;

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(MentorAttempt attempt, List<BasisEdge> edges) {
        String owner = attempt.getOwnerKind().name();
        var _ = rows.insertBasis(attempt.getId(), owner);
        for (var edge : edges) {
            if (rows.insertEdge(attempt.getId(), owner, edge) != 1) {
                throw new IllegalStateException("The attempt " + attempt.getId() + " has no basis to add an edge to");
            }
        }
    }
}
