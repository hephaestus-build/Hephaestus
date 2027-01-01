package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static java.time.temporal.ChronoUnit.MILLIS;
import static java.time.temporal.ChronoUnit.SECONDS;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

/**
 * How long a sync waits for GitLab and between two pages. The address of GitLab, which shares the prefix, is in the
 * GitLab adapter of Connections.
 *
 * @param graphqlTimeout         Timeout for GraphQL operations.
 * @param extendedGraphqlTimeout Timeout for complex GraphQL operations.
 * @param paginationThrottle     Delay between pagination requests, to stay below the rate limits of GitLab.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.integration.gitlab")
public record GitLabSyncProperties(
        @NotNull @DurationUnit(SECONDS) @DefaultValue("30s") Duration graphqlTimeout,
        @NotNull @DurationUnit(SECONDS) @DefaultValue("60s") Duration extendedGraphqlTimeout,

        @NotNull @DurationUnit(MILLIS) @DefaultValue("200ms")
        Duration paginationThrottle) {}
