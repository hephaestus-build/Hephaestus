package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountErasureContributor;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * A personal space ends with its owner's account: no one else could ever enter it. The erasure of an account, by the
 * person or on their request by an instance admin, ends the space ({@link WorkspaceLifecycleService#erasePersonalSpace}).
 */
@Component
@RequiredArgsConstructor
class PersonalSpaceErasureAdapter implements AccountErasureContributor {

    private final WorkspaceLifecycleService lifecycle;

    @Override
    public void eraseAccount(long accountId) {
        lifecycle.erasePersonalSpace(accountId);
    }

    /** Closes the space before a person-data erasure removes anything from it. */
    void suspend(long workspaceId) {
        lifecycle.suspendPersonalSpaceForErasure(workspaceId);
    }
}
