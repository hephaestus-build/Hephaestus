package de.tum.cit.aet.hephaestus.context.integrations.gitlab.declaration;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabActions;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabObservations;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabScope;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.status.GitLabIntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabIntegration implements Integration.Connect {
    @Bean
    public Integration<Void, Void, GitLabObservations.Change, GitLabScope> gitLabWork(
            Integration.Read<GitLabScope> read,
            GitLabIntegrationSyncRunner sync,
            AccessRule<GitLabScope> access,
            GitLabObservations observations,
            GitLabActions actions) {
        return new Integration<>(this, read, sync, access, observations, actions.actions());
    }

    @Override
    public String provider() {
        return "gitlab";
    }

    @Override
    public Integration.Server inspect(Requests.ConnectionClient client) {
        return client.send(GitLabWorkRequests.INSPECT, client.receiver());
    }

    @Override
    public Set<Requests.Read<?, ?>> reads() {
        return GitLabWorkRequests.READS;
    }
}
