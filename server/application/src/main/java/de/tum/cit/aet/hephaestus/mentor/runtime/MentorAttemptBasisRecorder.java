package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one writer of what an attempt read: its basis row, once, and its edges after any it already has, in order. Both
 * take the attempt's owner from the attempt row. It runs in the read's transaction, which holds the owner's write fence
 * and the attempt. It holds the basis row before it numbers an edge, so two writers of one attempt never take the same
 * number, even where one lease no longer keeps a second reader out.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorAttemptBasisRecorder {
    private final MentorAttemptBasisRepository rows;

    /**
     * Forgets what an earlier claim of a personal attempt read, before the claim that prepares now reads again. A board's
     * attempt keeps every read instead, and {@link MentorBoardAttempts} takes the latest.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void startPersonalRead(UUID attempt) {
        var _ = rows.deleteEdges(attempt, OwnerKind.PERSONAL.name());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(MentorAttempt attempt, List<BasisEdge> edges) {
        String owner = attempt.getOwnerKind().name();
        var _ = rows.insertBasis(attempt.getId(), owner);
        if (rows.lockBasis(attempt.getId(), owner).isEmpty())
            throw new IllegalStateException("The attempt " + attempt.getId() + " has no basis to add an edge to");
        for (var edge : edges) {
            if (rows.insertEdge(attempt.getId(), owner, edge) != 1) {
                throw new IllegalStateException("The attempt " + attempt.getId() + " has no basis to add an edge to");
            }
        }
    }
}
