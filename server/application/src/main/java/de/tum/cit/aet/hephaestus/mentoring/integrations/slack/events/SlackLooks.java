package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention.SlackMentorCopies;
import de.tum.cit.aet.hephaestus.mentoring.runtime.ToolDisconnects;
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
public class SlackLooks implements SlackMentorCopies {
    private final SlackChannelConsentEventRepository consentEvents;
    private final ToolDisconnects mentors;

    @Override
    public void forgetTeam(long workspaceId, String team) {
        mentors.forgetTool(workspaceId, team);
    }

    /** Nothing says whose messages a look showed, so this ends what every session wrote since the first active channel. */
    @Override
    public void forgetLooks(long workspaceId) {
        consentEvents.findFirstActiveTime(workspaceId).ifPresent(since -> mentors.forgetLooks(workspaceId, since));
    }
}
