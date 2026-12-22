package de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class GitLabConnectConfiguration {

    @Bean
    ConnectionRequestType gitLabConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.GITLAB, ReconnectGitLabRequestDTO.class);
    }
}
