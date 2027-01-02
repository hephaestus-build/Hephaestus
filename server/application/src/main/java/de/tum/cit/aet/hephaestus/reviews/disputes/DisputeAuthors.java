package de.tum.cit.aet.hephaestus.reviews.disputes;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Keeps every erasure out while a person disputes a result or decides about a dispute. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class DisputeAuthors {
    private final PersonDataCopyFence fence;
    private final Removals removals;

    /** Call it before every other lock of the transaction. An erasure that started before has ended, or it shows. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(long account) {
        fence.holdForCapture();
        if (!removals.holdForAccount(account, Removals.AccountWrite.RECORD))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Your account is being deleted.");
    }
}
