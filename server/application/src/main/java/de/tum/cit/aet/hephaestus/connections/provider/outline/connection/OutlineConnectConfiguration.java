package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionSettingsType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class OutlineConnectConfiguration {

    @Bean
    ConnectionRequestType outlineConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.OUTLINE, ConnectOutlineRequestDTO.class);
    }

    @Bean
    static ConnectionSettingsType outlineSettings() {
        return new ConnectionSettingsType(IntegrationKind.OUTLINE, "OUTLINE", OutlineConfig.class);
    }
}
