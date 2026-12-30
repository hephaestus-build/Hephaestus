package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.spi.EndedRunInputs;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@Profile("!specs & !cds-training")
@ConditionalOnAgentRuntime
public class AgentSandboxConfiguration {

    @Bean
    AgentSandboxes agentSandboxes(
            AgentSandboxRepository sandboxes,
            AgentRuns runs,
            TransactionTemplate transactions,
            MeterRegistry meters) {
        return new AgentSandboxes(sandboxes, runs, transactions, meters);
    }

    @Bean
    SourceCarrierSandboxes sourceCarrierSandboxes(
            AgentSandboxRepository sandboxes,
            AgentSandboxes owner,
            TransactionTemplate transactions,
            MeterRegistry meters) {
        return new SourceCarrierSandboxes(sandboxes, owner, transactions, meters);
    }

    @Bean
    SandboxRowCleanup sandboxRowCleanup(
            AgentSandboxRepository sandboxes,
            AgentSandboxes owner,
            AgentCapacityProperties capacity,
            TransactionTemplate transactions,
            MeterRegistry meters) {
        return new SandboxRowCleanup(sandboxes, owner, capacity, transactions, meters);
    }

    @Bean
    @ConditionalOnBackgroundWork
    ScheduledTaskRegistrar sandboxRowCleanupTask(SandboxRowCleanup cleanup, AgentCapacityProperties capacity) {
        var tasks = new ScheduledTaskRegistrar();
        Duration period = capacity.leaseRenewal();
        tasks.addFixedDelayTask(new FixedDelayTask(cleanup::clean, period, period));
        return tasks;
    }

    @Bean
    @ConditionalOnBackgroundWork
    ScheduledTaskRegistrar endedRunInputCleanup(EndedRunInputs inputs, AgentCapacityProperties capacity) {
        var tasks = new ScheduledTaskRegistrar();
        tasks.addFixedDelayTask(new FixedDelayTask(inputs::releaseEnded, capacity.leaseRenewal(), Duration.ZERO));
        return tasks;
    }
}
