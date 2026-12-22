package de.tum.cit.aet.hephaestus.connections.scm.github.connect;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class GitHubConnectConfiguration {

    @Bean
    ConnectionRequestType gitHubConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.GITHUB, ConnectGitHubRequestDTO.class);
    }
}
