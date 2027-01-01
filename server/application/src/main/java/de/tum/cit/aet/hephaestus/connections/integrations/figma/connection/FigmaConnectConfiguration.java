package de.tum.cit.aet.hephaestus.connections.integrations.figma.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionSettingsType;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class FigmaConnectConfiguration {
    @Bean
    ConnectableTool figmaTool() {
        return new ConnectableTool(
                IntegrationKind.FIGMA,
                true,
                Set.of("/webhooks/figma/**"),
                new ConnectableTool.ScopeWordsDTO("file", "files"),
                false,
                true,
                false);
    }

    @Bean
    ConnectionRequestType figmaConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.FIGMA, ConnectFigmaRequestDTO.class);
    }

    @Bean
    static ConnectionSettingsType figmaSettings() {
        return new ConnectionSettingsType(IntegrationKind.FIGMA, "FIGMA", FigmaConfig.class);
    }
}
