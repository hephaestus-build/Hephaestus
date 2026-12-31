package de.tum.cit.aet.hephaestus.mentor.integrations.slack.events;

import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.ToolDisconnects;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What sessions wrote after they looked at the messages of a workspace. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SlackLooks {
    private final SlackChannelConsentEventRepository consentEvents;
    private final ToolDisconnects mentors;

    /** Nothing says whose messages a look showed, so this ends what every session wrote since the first active channel. */
    public void forget(long workspaceId) {
        consentEvents.findFirstActiveTime(workspaceId).ifPresent(since -> mentors.forgetLooks(workspaceId, since));
    }
}
