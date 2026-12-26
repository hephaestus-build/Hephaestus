package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.event.WorkspacesInitializedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioningHook;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * Dispatch activation asynchronously so readiness listeners do not wait for provider calls.
 * {@link Order#value()} must let the inbox consumer initialize before {@link WorkspacesInitializedEvent} is published.
 */
@Component
@ConditionalOnBackgroundWork
@ConditionalOnServerRole
@Order(Ordered.LOWEST_PRECEDENCE)
public class WorkspaceStartupListener {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceStartupListener.class);

    private final WorkspaceActivationService workspaceActivationService;
    private final WorkspaceRepository workspaceRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final AsyncTaskExecutor applicationTaskExecutor;
    private final List<WorkspaceProvisioningHook> provisioningHooks;

    public WorkspaceStartupListener(
            WorkspaceActivationService workspaceActivationService,
            WorkspaceRepository workspaceRepository,
            ApplicationEventPublisher eventPublisher,
            AsyncTaskExecutor applicationTaskExecutor,
            List<WorkspaceProvisioningHook> provisioningHooks) {
        this.workspaceActivationService = workspaceActivationService;
        this.workspaceRepository = workspaceRepository;
        this.eventPublisher = eventPublisher;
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

        // The default workspaces run in order before the installation scan. A failed hook stops no other hook.
        log.info("Starting workspace provisioning");
        for (WorkspaceProvisioningHook hook : provisioningHooks) {
            try {
                hook.reconcile();
            } catch (Exception e) {
                log.error("Provisioning hook failed: hook={}", hook.getClass().getSimpleName(), e);
            }
        }

        // Phase 2: Signal that workspaces are initialized
        // Installation consumer can now start - it only needs workspaces to exist
        int workspaceCount = (int) workspaceRepository.count();
        log.info("Workspaces initialized: count={}", workspaceCount);
        eventPublisher.publishEvent(new WorkspacesInitializedEvent(workspaceCount));

        // Phase 3: Activate workspaces in parallel (repository reconciliation and full sync can
        // take a while)
        workspaceActivationService.activateWorkspaces(connected);
    }
}
