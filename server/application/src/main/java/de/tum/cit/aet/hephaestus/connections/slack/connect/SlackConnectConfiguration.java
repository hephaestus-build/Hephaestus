package de.tum.cit.aet.hephaestus.connections.slack.connect;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class SlackConnectConfiguration {

    @Bean
    ConnectionRequestType slackConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.SLACK, ConnectSlackRequestDTO.class);
    }
}
