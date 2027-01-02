package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettings;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettingsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Runs before the commit of the transaction that creates the workspace, so no workspace commits without its row. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class NewWorkspaceReviewSettings {

    private final ReviewSettingsRepository settings;
    private final OwnerScope owners;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceCreated(WorkspaceCreatedEvent event) {
        owners.ofWorkspaceJob(event.workspaceId());
        if (settings.findByWorkspaceId(event.workspaceId()).isEmpty()) {
            settings.save(new ReviewSettings(event.workspaceId()));
        }
    }
}
