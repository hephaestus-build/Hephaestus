package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
class GitHubIntegration implements Integration.Connect {
    @Bean
    Integration<Void, Void, GitHubObservations.Change, GitHubSelection.Scope> gitHubWork(
            GitHubRead read, GitHubSelection access, GitHubObservations observations, GitHubActions actions) {
        return new Integration<>(this, read, access, observations, actions.actions());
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
        return Set.of(
                GitHubWorkRequests.INSPECT,
                GitHubWorkRequests.REVISION,
                GitHubRequests.MESSAGES,
                GitHubRequests.THREADS);
    }
}
