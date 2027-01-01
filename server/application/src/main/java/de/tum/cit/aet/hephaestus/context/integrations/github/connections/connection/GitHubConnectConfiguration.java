package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class GitHubConnectConfiguration {

    @Bean
    ConnectableTool gitHubTool() {
        return new ConnectableTool(
                IntegrationKind.GITHUB,
                true,
                Set.of("/webhooks/github"),
                new ConnectableTool.ScopeWordsDTO("repository", "repositories"),
                true,
                true,
                true);
    }

    @Bean
    ConnectionRequestType gitHubConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.GITHUB, ConnectGitHubRequestDTO.class);
    }

    @Bean
    static ConnectionSettingsType gitHubAppSettings() {
        return new ConnectionSettingsType(IntegrationKind.GITHUB, "GITHUB_APP", GitHubAppConfig.class);
    }

    @Bean
    static ConnectionSettingsType gitHubTokenSettings() {
        return new ConnectionSettingsType(IntegrationKind.GITHUB, "GITHUB_PAT", GitHubPatConfig.class);
    }
}
