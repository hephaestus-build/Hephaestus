package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Commit the hold, request and account status together before the caller can see a pending reply. */
@NamedInterface("account-deletion")
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class AccountDeletionAdmission {

    private final PersonDataService personData;
    private final AccountDeletion accounts;

    @Transactional
    public boolean needsAdministrator(long accountId) {
        var request = personData.admitAccountErasure(accountId);
        accounts.softDelete(accountId);
        return request != null && request.getState() == PersonDataRequest.State.FAILED;
    }
}
