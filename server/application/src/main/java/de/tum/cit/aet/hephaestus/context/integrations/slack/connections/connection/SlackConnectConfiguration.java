package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistration;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class SlackConnectConfiguration {
    @Bean
    AppRegistration slackRegistration() {
        return new AppRegistration(
                IntegrationKind.SLACK,
                Set.of(ServerAddress.of("https://slack.com")),
                SlackConnectionStrategy.DEFAULT_SCOPES,
                Set.of(),
                true);
    }

    /** One Slack workspace for each workspace is a decision about the product, not a missing part. */
    @Bean
    ConnectableTool slackTool(@Value("${hephaestus.integration.slack.enabled:false}") boolean turnedOn) {
        return new ConnectableTool(
                IntegrationKind.SLACK,
                turnedOn,
                Set.of("/webhooks/slack/{app}", "/webhooks/slack/{app}/interactivity"),
                new ConnectableTool.ScopeWordsDTO("channel", "channels"));
    }

    @Bean
    ConnectionRequestType slackConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.SLACK, ConnectSlackRequestDTO.class);
    }

    @Bean
    static ConnectionSettingsType slackSettings() {
        return new ConnectionSettingsType(IntegrationKind.SLACK, "SLACK", SlackConfig.class);
    }
}
