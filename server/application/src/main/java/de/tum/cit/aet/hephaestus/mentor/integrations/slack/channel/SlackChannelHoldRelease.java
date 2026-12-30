package de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel.SlackChannelConsentService.SlackChannelActivatedEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Releases the reviews that waited for a paused channel, in the transaction that resumes it. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackChannelHoldRelease {
    private final AgentRuns runs;

    /** Dispatch rechecks each source in the workspace before it starts a sandbox. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onChannelResumed(SlackChannelActivatedEvent event) {
        if (event.resumed()) runs.releaseHolds(event.workspaceId(), AgentRunHold.SOURCE_PAUSED);
    }
}
