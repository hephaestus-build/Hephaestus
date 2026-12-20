package de.tum.cit.aet.hephaestus.agentruns.sandbox;

import de.tum.cit.aet.hephaestus.agentruns.runtime.AgentImageProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Declares the defaults in every role: a server without the agent runtime still builds the adapter that reads them. */
@Configuration(proxyBeanMethods = false)
class ReviewSandboxDefaultsConfiguration {
    @Bean
    ReviewSandboxDefaults reviewSandboxDefaults(AgentImageProperties image, SandboxProperties sandbox) {
        return new ReviewSandboxDefaults(
                image.reference(), sandbox.defaultResourceLimits().cpus());
    }
}
