package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** The session owns the input. The server needs only its address to tell it that the settings changed. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class WaitingSessions implements SessionWaits {
    private final SessionRecordRepository sessions;
    private final RuntimeClient runtime;
    private final TransactionTemplate transactions;
    private final OwnerScope owners;
    private final OrganizationJobs organizations;
    private final Workspaces workspaces;

    @Override
    public void register(long workspace, String address, UUID id, boolean budget) {
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            if (sessions.waitForModel(workspace, address, id, budget) != 1) throw new SecurityException();
        });
    }

    @Override
    public void clear(long workspace, String address, UUID id) {
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            sessions.resumed(workspace, address, id);
        });
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onResume(WorkspaceResumedEvent event) {
        resume(event.workspaceId());
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onChange(Changed event) {
        resume(event.workspaceId());
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onBudget(BudgetChanged event) {
        organizations.onInstallationChange(() -> {
            for (var workspace : workspaces.active()) resume(workspace.id());
        });
    }

    private void resume(long workspace) {
        var waiting = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            return sessions.waiting(workspace);
        }));
        for (var session : waiting) {
            var address = session.getAddress();
            var id = session.getModelWait();
            try {
                PersonalSessionOperations.value(runtime.post(
                        "control",
                        workspace,
                        "session:" + address,
                        "system",
                        id.toString(),
                        PersonalSessionOperations.body(address)
                                .put("op", "resume")
                                .put("generation", 1)));
            } catch (ResponseStatusException failure) {
                if (!PersonalSessionOperations.erased(failure)) throw failure;
            }
            // The resumed session can already have asked for another wait.
            clear(workspace, address, id);
        }
    }
}
