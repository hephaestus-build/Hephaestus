package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Coordinates the fences and durable processing restriction of a person's erasure. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PersonDataErasureHold {

    private final IdentityRestrictionService suppression;
    private final ErasureLocks locks;
    private final PersonDataCopyFence copies;
    private final AdministratorWorkspaceHold administratorWorkspaces;

    ErasureLocks locks() {
        return locks;
    }

    void acquire(List<PersonIdentity> identities) {
        if (PrivacyJournalReply.isBound()) {
            try {
                copies.holdForErasureInRequest();
            } catch (CannotAcquireLockException timeout) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Another erasure or a copy is still being processed. Try the erasure request again.",
                        timeout);
            }
        } else {
            copies.holdForErasure();
        }
        locks.holdForErasure(identities);
    }

    void suppress(
            PersonScope person,
            UUID requestId,
            boolean externalCopiesRemoved,
            boolean externalCopiesUnconfirmed,
            List<String> copyDigests) {
        suppression.suppress(person, requestId, externalCopiesRemoved, externalCopiesUnconfirmed, copyDigests);
    }

    /** Before a step locks the administrator's account ({@link AdministratorWorkspaceHold}). */
    void holdWorkspacesOfAdministrator(long administratorAccountId) {
        administratorWorkspaces.holdWorkspacesOf(administratorAccountId);
    }

    PersonDataCopyFence.Lease erase() {
        return copies.erase();
    }

    void release(UUID requestId) {
        suppression.release(requestId);
    }
}
