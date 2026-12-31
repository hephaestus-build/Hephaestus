package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredPersonalContextGrants;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackPersonalContextGrantRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Uses the repository directly, so erasure recovery works while Slack is turned off. */
@Component
@RequiredArgsConstructor
class SlackPersonalContextRecoveryAdapter implements RestoredPersonalContextGrants {
    private final SlackPersonalContextGrantRepository grants;
    private final Clock clock;

    @Override
    @Transactional
    public int revokeAllAgain() {
        return grants.revokeAll(clock.instant());
    }
}
