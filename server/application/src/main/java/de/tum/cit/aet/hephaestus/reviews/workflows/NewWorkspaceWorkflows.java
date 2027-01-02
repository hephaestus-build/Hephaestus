package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.learning.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Gives a new workspace the Workflows that ask questions. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class NewWorkspaceWorkflows {
    private final WorkflowVersionService workflows;

    /** Runs last before the commit that creates the workspace: each question names practices of the workspace. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceCreated(WorkspaceCreatedEvent event) {
        workflows.installAsking(event.workspaceId());
    }
}
