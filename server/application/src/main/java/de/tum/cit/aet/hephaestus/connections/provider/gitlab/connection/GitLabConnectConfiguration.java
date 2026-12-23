package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionSettingsType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class GitLabConnectConfiguration {

    @Bean
    ConnectionRequestType gitLabConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.GITLAB, ReconnectGitLabRequestDTO.class);
    }

    @Bean
    static ConnectionSettingsType gitLabSettings() {
        return new ConnectionSettingsType(IntegrationKind.GITLAB, "GITLAB", GitLabConfig.class);
    }
}
