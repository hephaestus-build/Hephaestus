package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioningHook;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * Run provisioning asynchronously so readiness listeners do not wait for provider calls.
 */
@Component
@ConditionalOnBackgroundWork
@ConditionalOnServerRole
@Order(Ordered.LOWEST_PRECEDENCE)
public class WorkspaceStartupListener {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceStartupListener.class);

    private final AsyncTaskExecutor applicationTaskExecutor;
    private final List<WorkspaceProvisioningHook> provisioningHooks;

    public WorkspaceStartupListener(
            AsyncTaskExecutor applicationTaskExecutor, List<WorkspaceProvisioningHook> provisioningHooks) {
        this.applicationTaskExecutor = applicationTaskExecutor;
        this.provisioningHooks = provisioningHooks;
    }

    @OrganizationJob(OrganizationJob.Scope.FIRST)
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        applicationTaskExecutor.execute(this::provision);
    }

    private void provision() {
        // A failed hook stops no other hook.
        log.info("Starting workspace provisioning");
        for (WorkspaceProvisioningHook hook : provisioningHooks) {
            try {
                hook.reconcile();
            } catch (Exception e) {
                log.error("Provisioning hook failed: hook={}", hook.getClass().getSimpleName(), e);
            }
        }
    }
}
