package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitMirrorRetention;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/** Its own scheduler thread: a sweep must not wait on a {@code @Scheduled} task. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
@ConditionalOnBackgroundWork
class GitMirrorRetentionSchedule {
    @Bean
    ScheduledTaskRegistrar gitMirrorRetentionTasks(
            GitMirrorRetention retention, OrganizationJobs organizations, Workspaces workspaces) {
        var tasks = new ScheduledTaskRegistrar();
        tasks.addFixedDelayTask(new FixedDelayTask(
                () -> retention.removeUnretainedMirrors(organizations, workspaces::allIds),
                Duration.ofMinutes(1),
                Duration.ofMinutes(1)));
        tasks.addFixedDelayTask(new FixedDelayTask(
                retention::evictLeastRecentlyUsedMirrors, Duration.ofMinutes(1), Duration.ofMinutes(1)));
        return tasks;
    }
}
