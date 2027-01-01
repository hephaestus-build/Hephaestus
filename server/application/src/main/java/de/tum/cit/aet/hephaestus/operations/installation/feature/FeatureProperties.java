package de.tum.cit.aet.hephaestus.operations.installation.feature;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for operational feature flags.
 * <p>
 * Maps to {@code hephaestus.features.flags} in application.yml:
 * <pre>{@code
 * hephaestus:
 *   features:
 *     flags:
 *       page-experience-metrics: false
 * }</pre>
 *
 * @param flags map of feature flag keys to their enabled state
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.features")
public record FeatureProperties(@DefaultValue Map<String, Boolean> flags) {}
