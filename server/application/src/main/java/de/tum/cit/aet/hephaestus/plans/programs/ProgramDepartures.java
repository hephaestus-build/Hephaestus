package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MembershipEndedEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * No program is for a person who left the workspace, and none names them as the person to ask. Each runtime role has the
 * services that end a membership, so each has this listener too.
 */
@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class ProgramDepartures {
    private final ProgramPersonRepository people;
    private final OwnerScope owners;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onDeparture(MembershipEndedEvent event) {
        owners.inWorkspaceJob(event.workspaceId(), () -> people.deleteDeparted(event.workspaceId(), event.accountId()));
    }
}
