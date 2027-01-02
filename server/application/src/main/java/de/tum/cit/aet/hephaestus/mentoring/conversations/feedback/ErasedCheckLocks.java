package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The locks of the checks that the erasure of a person deletes. The step that deletes the checks calls this first, in
 * the same transaction, in the id order of every deletion of checks.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ErasedCheckLocks {
    private final CheckRepository checks;

    /** Locks every check that the step deletes. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(long workspaceId, Collection<UUID> checkIds) {
        checks.lockInIdOrder(workspaceId, checkIds.stream().distinct().toArray(UUID[]::new));
    }

    /** Each check that one of these replaced stays replaced when the step deletes these. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void keepReplaced(long workspaceId, Collection<UUID> checkIds) {
        checks.keepReplaced(workspaceId, checkIds.stream().distinct().toArray(UUID[]::new));
    }
}
