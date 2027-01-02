package de.tum.cit.aet.hephaestus.context.integrations.github.declaration;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubActions;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubObservations;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubScope;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status.GitHubIntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
public class GitHubIntegration implements Integration.Connect {
    @Bean
    public Integration<Void, Void, GitHubObservations.Change, GitHubScope> gitHubWork(
            Integration.Read<GitHubScope> read,
            GitHubIntegrationSyncRunner sync,
            AccessRule<GitHubScope> access,
            GitHubObservations observations,
            GitHubActions actions) {
        return new Integration<>(this, read, sync, access, observations, actions.actions());
    }

    @Override
    public String provider() {
        return "github";
    }

    @Override
    public Integration.Server inspect(Requests.ConnectionClient client) {
        return client.send(GitHubWorkRequests.INSPECT, client.receiver());
    }

    @Override
    public Set<Requests.Read<?, ?>> reads() {
        return GitHubWorkRequests.READS;
    }
}
