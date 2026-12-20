package de.tum.cit.aet.hephaestus.integration.slack.retention;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackWorkspacePurgeAdapter implements WorkspacePurgeContributor {

    static final int PURGE_ORDER = -200;

    private final SlackWorkspaceContentEraser contentEraser;
    private final SlackParticipantConsentRepository participantConsent;
    private final SlackChannelConsentEventRepository channelHistory;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        contentEraser.eraseWorkspace(workspaceId);
        // The choices and the channel history that a disconnect keeps end with the workspace.
        var _ = participantConsent.deleteByWorkspaceId(workspaceId);
        channelHistory.deleteByWorkspaceId(workspaceId);
    }

    @Override
    public int getOrder() {
        return PURGE_ORDER;
    }
}
