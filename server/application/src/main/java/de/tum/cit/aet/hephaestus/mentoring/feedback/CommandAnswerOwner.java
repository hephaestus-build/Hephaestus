package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.contract.Message;
import de.tum.cit.aet.hephaestus.actions.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** An answer to a review command that an earlier release queued goes out only while the work exists and the workspace monitors its repository. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CommandAnswerOwner implements MessageOwner {
    private final Evidence evidence;

    @Override
    public boolean mayGo(long workspaceId, Message.Place place) {
        return evidence.work(workspaceId, place.itemId())
                .filter(work -> work.connectionId() == place.connectionId())
                .isPresent();
    }
}
