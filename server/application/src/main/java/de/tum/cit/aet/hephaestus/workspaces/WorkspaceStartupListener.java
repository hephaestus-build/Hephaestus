package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioningHook;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * Dispatch activation asynchronously so readiness listeners do not wait for provider calls.
 */
@Component
@ConditionalOnBackgroundWork
@ConditionalOnServerRole
@Order(Ordered.LOWEST_PRECEDENCE)
public class WorkspaceStartupListener {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceStartupListener.class);

    private final WorkspaceActivationService workspaceActivationService;
    private final AsyncTaskExecutor applicationTaskExecutor;
    private final List<WorkspaceProvisioningHook> provisioningHooks;

    public WorkspaceStartupListener(
            WorkspaceActivationService workspaceActivationService,
            AsyncTaskExecutor applicationTaskExecutor,
            List<WorkspaceProvisioningHook> provisioningHooks) {
        this.workspaceActivationService = workspaceActivationService;
        this.applicationTaskExecutor = applicationTaskExecutor;
        this.provisioningHooks = provisioningHooks;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        applicationTaskExecutor.execute(this::provisionAndActivate);
    }

    private void provisionAndActivate() {
        // A connection that the provisioning makes or releases starts its own sync, so only the earlier ones start
        // here.
        Set<Long> connected = Set.of();
        try {
            connected = workspaceActivationService.connectedWorkspaces();
        } catch (Exception e) {
            log.error("Failed to read the connected workspaces, continuing without their startup sync", e);
        }

        // A failed hook stops no other hook.
        log.info("Starting workspace provisioning");
        for (WorkspaceProvisioningHook hook : provisioningHooks) {
            try {
                hook.reconcile();
            } catch (Exception e) {
                log.error("Provisioning hook failed: hook={}", hook.getClass().getSimpleName(), e);
            }
        }

        workspaceActivationService.activateWorkspaces(connected);
    }
}
