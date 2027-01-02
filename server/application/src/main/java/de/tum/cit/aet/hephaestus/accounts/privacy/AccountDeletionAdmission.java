package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Commit the hold, request and account status together before the caller can see a pending reply. */
@NamedInterface("account-deletion")
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class AccountDeletionAdmission {

    private final PersonDataService personData;
    private final AccountDeletion accounts;

    /** Who finishes an accepted deletion. */
    public enum Finish {
        HEPHAESTUS,
        INSTANCE_ADMIN
    }

    /**
     * @param reference names the request to an administrator. It is random and opens nothing
     * @param emailFollows whether the person gets an email when the erasure ends
     */
    public record Accepted(Finish finish, UUID reference, boolean emailFollows) {}

    /** Deletes the account: puts it on hold, revokes its sessions and starts the erasure of its data. */
    @Transactional
    public Accepted requestDeletion(long accountId) {
        var request = personData.admitOwnErasure(accountId);
        if (request == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "This account is already deleted.");
        accounts.softDelete(accountId);
        return new Accepted(
                request.getState() == PersonDataRequest.State.FAILED ? Finish.INSTANCE_ADMIN : Finish.HEPHAESTUS,
                request.getId(),
                request.isNoticeFollowing());
    }
}
