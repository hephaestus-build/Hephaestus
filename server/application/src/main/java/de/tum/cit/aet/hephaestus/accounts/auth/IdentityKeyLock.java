package de.tum.cit.aet.hephaestus.accounts.auth;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Serializes exact identity ownership before account rows are locked. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class IdentityKeyLock {
    private final IdentityRepository identityRepository;
    private final PersonDataWriteFence writeFence;

    @Transactional(propagation = Propagation.MANDATORY)
    public void holdAndLock(List<PersonIdentity> identities) {
        if (!holdAndLockAdmitted(identities))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This identity is being erased.");
    }

    /**
     * Takes the locks of {@link #holdAndLock}, every fence and then every ownership key in one sorted batch, and admits
     * nobody. A later hold of the same identities re-enters.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdBeforeAdmission(List<PersonIdentity> identities) {
        writeFence.holdBeforeAdmission(identities);
        lockOwnership(identities);
    }

    /** Like {@link #holdAndLock}, but a restricted identity is a {@code false} result, not an exception. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryHoldAndLock(List<PersonIdentity> identities) {
        return holdAndLockAdmitted(identities);
    }

    private boolean holdAndLockAdmitted(List<PersonIdentity> identities) {
        if (!writeFence.holdForWrite(identities)) return false;
        lockOwnership(identities);
        return true;
    }

    private void lockOwnership(List<PersonIdentity> identities) {
        identityRepository.lockOwnership(
                identities.stream().map(PersonIdentity::providerId).toArray(Long[]::new),
                identities.stream().map(PersonIdentity::subject).toArray(String[]::new),
                identities.stream().map(PersonIdentity::providerTeamId).toArray(String[]::new));
    }
}
