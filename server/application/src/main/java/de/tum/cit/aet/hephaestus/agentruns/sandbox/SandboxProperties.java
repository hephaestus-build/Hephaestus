package de.tum.cit.aet.hephaestus.agentruns.sandbox;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Server sandbox capacity and lifecycle settings under {@code hephaestus.sandbox}.
 *
 * @param maxConcurrentContainers the most review sandboxes this server runs at once
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.sandbox")
public record SandboxProperties(@DefaultValue("5") @Min(1) int maxConcurrentContainers) {}
