package de.tum.cit.aet.hephaestus.mentoring.privacy.sessions;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionAbsorption;
import de.tum.cit.aet.hephaestus.mentoring.sessions.SessionRecordRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Starts the transfer of each session when one account takes in another. */
@Component
@Order(30)
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SessionAbsorptionContributor implements AccountAbsorptionContributor {
    private final SessionRecordRepository sessions;
    private final ApplicationEventPublisher events;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        // The rows name every store, also a closed one in a workspace that the person was never a member of. This
        // transaction takes them and stores a publication for each, so no store is without a name in between.
        for (long workspace : sessions.takeOfAbsorbed(unclaimedAccountId, claimedAccountId)) {
            events.publishEvent(
                    new PersonalSessionAbsorption.Transfer(workspace, unclaimedAccountId, claimedAccountId));
        }
    }
}
