package de.tum.cit.aet.hephaestus.mentoring.privacy.sessions;

import de.tum.cit.aet.hephaestus.mentoring.privacy.sessions.ConversationHistory.EraseSession;
import de.tum.cit.aet.hephaestus.mentoring.sessions.CopyEnds;
import de.tum.cit.aet.hephaestus.mentoring.sessions.SessionRecordRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Starts the erasure of each session of a workspace that is purged. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SessionPurgeContributor implements WorkspacePurgeContributor {
    private final SessionRecordRepository sessions;
    private final ApplicationEventPublisher events;
    private final CopyEnds copies;

    @Override
    public int getOrder() {
        return -151;
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        // A member could still download what Hephaestus said here.
        copies.withdrawExports(workspaceId);
        var addresses = sessions.takeOfWorkspace(workspaceId);
        for (String address : addresses) events.publishEvent(new EraseSession(workspaceId, address));
    }
}
