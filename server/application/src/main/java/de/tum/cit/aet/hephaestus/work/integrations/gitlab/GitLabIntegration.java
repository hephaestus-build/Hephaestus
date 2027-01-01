package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
class GitLabIntegration implements Integration.Connect {
    @Bean
    Integration<Void, Void, GitLabObservations.Change, GitLabSelection.Scope> gitLabWork(
            GitLabRead read, GitLabSelection access, GitLabObservations observations) {
        return new Integration<>(this, read, access, observations, List.of());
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
        return Set.of(GitLabWorkRequests.INSPECT, GitLabWorkRequests.REVISION, GitLabWorkRequests.DIFFS, GitLabWorkRequests.TESTS);
    }
}
