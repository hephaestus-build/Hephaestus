package de.tum.cit.aet.hephaestus.connections.provider.gitlab.client;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
class GitLabWebClientConfiguration {
    @Bean
    GitLabWebClients gitLabWebClients(ObjectProvider<WebClient.Builder> builders, ScmServerEndpointPolicy endpoints) {
        return () -> builders.getObject().clientConnector(endpoints.connector());
    }
}
