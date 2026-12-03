package de.tum.cit.aet.hephaestus.core.auth.consent;

import de.tum.cit.aet.hephaestus.core.auth.spi.ConsentGate;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import org.springframework.stereotype.Component;

/**
 * The consent gate's rule for a caller that decides before the gate runs. It holds in every profile, also where the
 * gate's interceptor is not registered, so such a caller fails closed.
 */
@Component
@ConditionalOnServerRole
class NoticeConsentGate implements ConsentGate {

    private final ConsentService service;

    NoticeConsentGate(ConsentService service) {
        this.service = service;
    }

    @Override
    public boolean admits(long accountId) {
        return service.hasCompletedCurrentNotice(accountId);
    }
}
