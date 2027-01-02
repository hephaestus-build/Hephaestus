package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.retention;

import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackPurgeContributor implements WorkspacePurgeContributor {

    static final int PURGE_ORDER = -200;

    private final SlackDataEraser dataEraser;
    private final SlackParticipantConsentRepository participantConsent;
    private final SlackChannelConsentEventRepository channelHistory;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        dataEraser.eraseWorkspace(workspaceId);
        // The choices and the channel history that a disconnect keeps end with the workspace.
        var _ = participantConsent.deleteByWorkspaceId(workspaceId);
        channelHistory.deleteByWorkspaceId(workspaceId);
    }

    @Override
    public int getOrder() {
        return PURGE_ORDER;
    }
}
