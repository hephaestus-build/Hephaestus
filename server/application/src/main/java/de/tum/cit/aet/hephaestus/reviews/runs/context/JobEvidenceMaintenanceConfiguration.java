package de.tum.cit.aet.hephaestus.reviews.runs.context;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.checks.context.EvidenceReconciler;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Maintenance of the server's evidence copies, without enabling server-wide {@code @Scheduled} methods.
 * Test and build profiles invoke maintenance explicitly.
 */
@Configuration(proxyBeanMethods = false)
@WorkspaceAgnostic("Server-local cleanup rechecks each workspace-scoped job and attempt owner before removal")
@ConditionalOnServerRole
class JobEvidenceMaintenanceConfiguration {
    private final EvidenceReconciler reconciler;

    JobEvidenceMaintenanceConfiguration(EvidenceReconciler reconciler) {
        this.reconciler = reconciler;
    }

    @Bean
    @ConditionalOnBackgroundWork
    ScheduledTaskRegistrar evidenceReconcileTasks() {
        var tasks = new ScheduledTaskRegistrar();
        tasks.addFixedDelayTask(new FixedDelayTask(reconciler::reconcile, EvidenceReconciler.INTERVAL, Duration.ZERO));
        return tasks;
    }
}
