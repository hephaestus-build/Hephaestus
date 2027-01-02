package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistration;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class FigmaConnectConfiguration {
    @Bean
    AppRegistration figmaRegistration() {
        return new AppRegistration(
                IntegrationKind.FIGMA,
                Set.of(ServerAddress.of(FigmaApi.ORIGIN.toString())),
                FigmaConnectionStrategy.REQUIRED,
                Set.of("folders:read"),
                false);
    }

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
