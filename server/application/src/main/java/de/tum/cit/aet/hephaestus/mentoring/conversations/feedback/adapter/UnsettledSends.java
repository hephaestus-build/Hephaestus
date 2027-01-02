package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.UnsettledComments;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The comments of shared sessions that wait for the answer of a person ({@link ItemSends#settle}). Each readback ended
 * before, so the erasure does not ask the tool again.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class UnsettledSends implements UnsettledComments {
    private final OwnerScope owners;
    private final ItemSends sends;

    @Override
    public int count(long workspaceId) {
        var count = new AtomicInteger();
        // The rest of the purge keeps its own scope.
        owners.inWorkspaceJob(workspaceId, () -> count.set(sends.countUncertain(workspaceId)));
        return count.get();
    }
}
