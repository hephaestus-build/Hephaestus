package de.tum.cit.aet.hephaestus.connections.provider.figma.connection;

import de.tum.cit.aet.hephaestus.connections.provider.ConnectionSettingsType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class FigmaConnectConfiguration {
    @Bean
    static ConnectionSettingsType figmaSettings() {
        return new ConnectionSettingsType("FIGMA", FigmaConfig.class);
    }
}
