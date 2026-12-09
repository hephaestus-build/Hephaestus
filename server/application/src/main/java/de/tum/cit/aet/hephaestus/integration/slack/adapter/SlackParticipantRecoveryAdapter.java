package de.tum.cit.aet.hephaestus.integration.slack.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredSlackParticipants;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackPersonErasureService;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The opt-out that a participant's choice stores and erases, again, with no journal fact. It uses the repositories
 * directly, so recovery works while Slack is turned off. Slack's own erasure service also removes the durable actions
 * that address the person; it exists only while Slack is turned on.
 */
@Component
@ConditionalOnServerRole
class SlackParticipantRecoveryAdapter implements RestoredSlackParticipants {
    private final SlackParticipantConsentRepository consents;
    private final SlackMessageRepository messages;
    private final ObjectProvider<SlackPersonErasureService> erasure;

    SlackParticipantRecoveryAdapter(
            SlackParticipantConsentRepository consents,
            SlackMessageRepository messages,
            ObjectProvider<SlackPersonErasureService> erasure) {
        this.consents = consents;
        this.messages = messages;
        this.erasure = erasure;
    }

    @Override
    @Transactional
    public void withdrawAgain(long workspaceId, String slackUserId, Instant decidedAt) {
        // The decision lock and the older-choice guard are the live path's: a later opt-in that the restore holds
        // stays.
        consents.lockDecision(workspaceId, slackUserId);
        consents.decide(workspaceId, slackUserId, true, decidedAt);
        var service = erasure.getIfAvailable();
        if (service != null) service.erasePerson(workspaceId, null, slackUserId);
        else messages.deleteByWorkspaceIdAndAuthorSlackUserId(workspaceId, slackUserId);
    }
}
