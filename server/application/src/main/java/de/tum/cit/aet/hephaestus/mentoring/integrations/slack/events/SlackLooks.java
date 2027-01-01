package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Tells the sessions of a workspace what of its Slack they must forget. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SlackLooks {
    private final SlackChannelConsentEventRepository consentEvents;
    private final ToolDisconnects mentors;

    /** Nothing says whose messages a look showed, so this ends what every session wrote since the first active channel. */
    public void forgetLooks(long workspaceId) {
        consentEvents.findFirstActiveTime(workspaceId).ifPresent(since -> mentors.forgetLooks(workspaceId, since));
    }
}
