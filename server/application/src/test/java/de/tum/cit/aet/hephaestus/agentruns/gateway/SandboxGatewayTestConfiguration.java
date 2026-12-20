package de.tum.cit.aet.hephaestus.agentruns.gateway;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

/**
 * The gateway for a test that builds its own context. The application scans these classes, but such a context holds only
 * what it imports.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import({SandboxGatewayConfiguration.class, GatewayLimitsConfiguration.class})
public class SandboxGatewayTestConfiguration {}
