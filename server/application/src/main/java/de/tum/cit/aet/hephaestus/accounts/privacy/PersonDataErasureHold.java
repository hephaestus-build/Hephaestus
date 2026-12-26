package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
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
class PersonDataErasureHold {

    private final IdentityRestrictionService suppression;
    private final PersonRemovals removals;
    private final PersonDataCopyFence copies;
    private final AdministratorWorkspaceHold administratorWorkspaces;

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
        removals.holdForErasure(identities);
    }

    void suppress(
            PersonScope person, UUID requestId, boolean externalCopiesRemoved, boolean externalCopiesUnconfirmed) {
        suppression.suppress(person, requestId, externalCopiesRemoved, externalCopiesUnconfirmed);
    }

    /** Before a step locks the administrator's account ({@link AdministratorWorkspaceHold}). */
    void holdWorkspacesOfAdministrator(long administratorAccountId) {
        administratorWorkspaces.holdWorkspacesOf(administratorAccountId);
    }

    /** How long a pass looks for the end of the writes that are open when it starts. */
    Duration firstLookAtOpenWrites() {
        return PersonDataOpenWrites.FIRST_LOOK;
    }

    PersonDataCopyFence.Lease erase() {
        return copies.erase();
    }

    void release(UUID requestId) {
        suppression.release(requestId);
    }
}
