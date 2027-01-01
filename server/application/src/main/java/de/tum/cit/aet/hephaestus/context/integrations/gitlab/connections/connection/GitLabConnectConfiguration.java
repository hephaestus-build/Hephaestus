package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class GitLabConnectConfiguration {

    @Bean
    ConnectableTool gitLabTool(@Value("${hephaestus.integration.gitlab.enabled:false}") boolean turnedOn) {
        return new ConnectableTool(
                IntegrationKind.GITLAB,
                turnedOn,
                Set.of("/webhooks/gitlab/connections/**"),
                new ConnectableTool.ScopeWordsDTO("project", "projects"),
                false,
                true,
                true);
    }

    @Bean
    ConnectionRequestType gitLabConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.GITLAB, ReconnectGitLabRequestDTO.class);
    }

    @Bean
    static ConnectionSettingsType gitLabSettings() {
        return new ConnectionSettingsType(IntegrationKind.GITLAB, "GITLAB", GitLabConfig.class);
    }
}
