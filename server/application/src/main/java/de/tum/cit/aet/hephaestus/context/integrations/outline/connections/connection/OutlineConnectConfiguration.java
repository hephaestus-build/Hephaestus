package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistration;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class OutlineConnectConfiguration {
    @Bean
    AppRegistration outlineRegistration(
            @Value("${hephaestus.integration.outline.allowed-origins:}") Set<String> origins) {
        return new AppRegistration(
                IntegrationKind.OUTLINE,
                origins.stream()
                        .filter(s -> !s.isBlank())
                        .map(OutlineOriginPolicy::originOf)
                        .map(ServerAddress::of)
                        .collect(Collectors.toUnmodifiableSet()),
                Set.of("read"),
                Set.of(),
                false);
    }

    @Bean
    ConnectableTool outlineTool(@Value("${hephaestus.integration.outline.enabled:false}") boolean turnedOn) {
        return new ConnectableTool(
                IntegrationKind.OUTLINE,
                turnedOn,
                Set.of("/webhooks/outline/**"),
                new ConnectableTool.ScopeWordsDTO("collection", "collections"),
                false,
                true,
                true);
    }

    @Bean
    ConnectionRequestType outlineConnectionRequest() {
        return new ConnectionRequestType(IntegrationKind.OUTLINE, ConnectOutlineRequestDTO.class);
    }

    @Bean
    static ConnectionSettingsType outlineSettings() {
        return new ConnectionSettingsType(IntegrationKind.OUTLINE, "OUTLINE", OutlineConfig.class);
    }
}
