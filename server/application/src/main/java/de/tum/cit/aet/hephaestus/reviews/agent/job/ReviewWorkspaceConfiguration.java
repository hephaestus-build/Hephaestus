package de.tum.cit.aet.hephaestus.reviews.agent.job;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** The server's review workspaces: the archives that a review sandbox downloads. */
@Configuration(proxyBeanMethods = false)
@Profile("!specs & !cds-training")
@ConditionalOnAgentRuntime
class ReviewWorkspaceConfiguration {

    @Bean
    SandboxWorkspaceManager sandboxWorkspaceManager() {
        return new SandboxWorkspaceManager();
    }
}
