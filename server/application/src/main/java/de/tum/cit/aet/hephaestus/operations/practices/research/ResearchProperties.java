package de.tum.cit.aet.hephaestus.operations.practices.research;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Bound to {@code hephaestus.research.*}.
 *
 * @param minPeople Smallest number of participants that a research dataset may hold (ADR 0141 decision 2). A release
 *     with fewer participants is refused and records nothing. At least 20: the server does not start with a lower
 *     value.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.research")
public record ResearchProperties(
        @DefaultValue("20") @Min(20) int minPeople) {}
