package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.security.HostAddresses;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.UnknownHostException;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The sandbox owner where the sandbox namespace's Kubernetes client is: a server with sandboxes (ADR 0079 § Runtime
 * components).
 */
@Configuration(proxyBeanMethods = false)
@Profile("!specs & !cds-training")
@ConditionalOnAgentRuntime
public class AgentSandboxConfiguration {

    @Bean
    AgentSandboxes agentSandboxes(
            AgentSandboxRepository sandboxes,
            WorkspaceLocks workspaces,
            AgentRuns runs,
            SandboxClaims claims,
            AttemptTokenIssuer tokens,
            TransactionTemplate transactions,
            AgentSandboxProperties properties,
            MeterRegistry meters) {
        return new AgentSandboxes(
                sandboxes,
                workspaces,
                runs,
                claims,
                tokens,
                transactions,
                properties.gatewayUrl(),
                AgentSandboxConfiguration::address,
                meters);
    }

    @Bean
    SourceCarrierSandboxes sourceCarrierSandboxes(
            AgentSandboxRepository sandboxes,
            AgentSandboxes owner,
            AgentRuns runs,
            TransactionTemplate transactions,
            MeterRegistry meters) {
        return new SourceCarrierSandboxes(sandboxes, owner, runs, transactions, meters);
    }

    @Bean
    AgentSandboxReaper agentSandboxReaper(
            AgentSandboxRepository sandboxes,
            AgentSandboxes owner,
            SandboxClaims claims,
            AgentCapacityProperties capacity,
            TransactionTemplate transactions,
            MeterRegistry meters) {
        return new AgentSandboxReaper(sandboxes, owner, claims, capacity, transactions, meters);
    }

    /**
     * Its own scheduler thread, so it never waits behind a {@code @Scheduled} task. The reaper ticks as often as a
     * holder renews its lease, the capacity home's one period for taking work back.
     */
    @Bean
    @ConditionalOnBackgroundWork
    ScheduledTaskRegistrar agentSandboxReaperTask(AgentSandboxReaper reaper, AgentCapacityProperties capacity) {
        var tasks = new ScheduledTaskRegistrar();
        Duration period = capacity.leaseRenewal();
        tasks.addFixedDelayTask(new FixedDelayTask(reaper::reap, period, period));
        return tasks;
    }

    private static String address(String host) {
        try {
            return HostAddresses.resolve(host)[0].getHostAddress();
        } catch (UnknownHostException e) {
            throw new IllegalStateException("The sandbox gateway host does not resolve", e);
        }
    }
}
