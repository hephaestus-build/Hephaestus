package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Finds the owner's case for a comparison while its access lasts. Any other case is not found. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AvailableCases {
    private final CaseRows cases;
    private final CaseAccess access;

    CaseAccess.Capture forTrial(long ws, long owner, UUID ref) {
        return cases.findForTrial(ws, owner, ref)
                .filter(c -> access.check(c, false) == CaseAccess.Access.AVAILABLE)
                .orElseThrow(AvailableCases::unknown);
    }

    CaseAccess.Capture require(long ws, long owner, UUID ref) {
        return cases.find(ws, owner, ref)
                .filter(c -> access.check(c, false) == CaseAccess.Access.AVAILABLE)
                .orElseThrow(AvailableCases::unknown);
    }

    static EntityNotFoundException unknown() {
        return new EntityNotFoundException("We could not find this case or comparison.");
    }
}
