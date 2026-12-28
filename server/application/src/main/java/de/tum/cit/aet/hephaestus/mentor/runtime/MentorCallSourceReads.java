package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorCallSourceReads implements MentorCallSources {
    private final MentorCallSourceRepository rows;
    private final PersonDataCopyFence copies;
    private final WorkspaceLocks workspaces;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForCall(UUID attemptId, long leaseEpoch) {
        copies.holdForCapture();
        var row = rows.source(attemptId, leaseEpoch).orElse(null);
        // Before the budget: a purge locks the workspace first and deletes the budgets later.
        return row != null && workspaces.holdActive(row.getWorkspaceId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Source> source(UUID attemptId, long leaseEpoch) {
        return rows.source(attemptId, leaseEpoch)
                .map(row -> new Source(row.getWorkspaceId(), row.getBoardId(), row.getReviewId()));
    }
}
