package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
            GitLabRead read, GitLabSelection access, GitLabObservations observations, GitLabActions actions) {
        return new Integration<>(this, read, access, observations, actions.actions());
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
        return Set.of(
                GitLabWorkRequests.INSPECT,
                GitLabWorkRequests.REVISION,
                GitLabWorkRequests.DIFFS,
                GitLabWorkRequests.JOB_VISIBILITY,
                GitLabWorkRequests.TESTS,
                GitLabNotes.DISCUSSIONS,
                GitLabNotes.AWARDS);
    }
}
