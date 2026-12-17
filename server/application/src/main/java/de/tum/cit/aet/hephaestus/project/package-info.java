/**
 * Project teams: the people a team's work belongs to, and the authority to receive it (ADR 0165). It captures and
 * judges nothing, and Practice Review does not depend on it.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Project Teams",
        allowedDependencies = {
            "core",
            "core::auth-dto",
            "core::auth-ratelimit",
            "core::auth-reference",
            "core::auth-spi",
            "core::config-audit-spi",
            "core::current-account",
            "core::exception",
            "core::installed-client-kinds",
            "core::mcp-spi",
            "core::person-data",
            "core::runtime",
            "core::web",
            "integration.core::spi",
            "practices::spi",
            "workspace::authorization",
            "workspace::context",
            "workspace::spi"
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.project;
