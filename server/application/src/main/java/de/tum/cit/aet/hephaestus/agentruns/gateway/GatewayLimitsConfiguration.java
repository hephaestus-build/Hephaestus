package de.tum.cit.aet.hephaestus.agentruns.gateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Declares the limits in every role: a server without the agent runtime has no gateway, but a scan's budget reads them. */
@Configuration(proxyBeanMethods = false)
class GatewayLimitsConfiguration {
    @Bean
    GatewayLimits gatewayLimits(SandboxGatewayProperties properties) {
        return GatewayLimits.of(properties);
    }
}
