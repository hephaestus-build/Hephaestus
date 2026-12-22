package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class OutlineConnectConfiguration {

    @Bean
    ConnectionRequestType outlineConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.OUTLINE, ConnectOutlineRequestDTO.class);
    }
}
