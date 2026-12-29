package de.tum.cit.aet.hephaestus.agentruns.gateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class GatewayLimitsConfiguration {
    @Bean
    GatewayLimits gatewayLimits(SandboxGatewayProperties properties) {
        return GatewayLimits.of(properties);
    }
}
