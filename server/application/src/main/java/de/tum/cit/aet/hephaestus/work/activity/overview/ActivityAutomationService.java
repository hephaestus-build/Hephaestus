package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.PersonSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class ActivityAutomationService {
    private final ActivityPeopleQueryRepository people;
    private final PersonDataCopyFence fence;
    private final PersonSettings personSettings;

    @Transactional
    public void classify(long workspaceId, long userId, boolean treatAsAutomation) {
        fence.holdForCapture();
        if (!people.canClassify(workspaceId, userId)) throw new EntityNotFoundException("Contributor", userId);
        personSettings.markAutomated(workspaceId, userId, treatAsAutomation);
    }
}
