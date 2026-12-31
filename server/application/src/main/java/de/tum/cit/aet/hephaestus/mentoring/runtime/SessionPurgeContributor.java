package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.mentoring.runtime.MentorHistory.EraseSession;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import java.util.ArrayList;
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
        var addresses = sessions.takeOfWorkspace(workspaceId);
        // A member could still download what their Mentor said here.
        var people = new ArrayList<Long>();
        for (String address : addresses) {
            Long person = Sessions.personOf(workspaceId, address);
            if (person != null) people.add(person);
        }
        copies.withdrawExports(people);
        for (String address : addresses) events.publishEvent(new EraseSession(workspaceId, address));
    }
}
