package de.tum.cit.aet.hephaestus.agentruns.sandbox;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** The limits of the sandboxes that the server starts. */
@Configuration(proxyBeanMethods = false)
@Profile("!specs & !cds-training")
@ConditionalOnAgentRuntime
@EnableConfigurationProperties(SandboxProperties.class)
public class SandboxRuntimeConfiguration {}
