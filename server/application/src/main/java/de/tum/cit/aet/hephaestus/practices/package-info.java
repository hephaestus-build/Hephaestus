/**
 * Definitions and versions of practices.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Practices",
        allowedDependencies = {
            "accounts::access",
            "accounts::audited",
            "accounts::auth-dto",
            "accounts::auth-reference",
            "accounts::config-audit-spi",
            "accounts::identity",
            "accounts::mcp-spi",
            "accounts::person-data",
            "platform::errors",
            "platform::logging",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::web",
            "work::evidence",
            "work::items",
            "work::registry",
            "work::spi",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::events",
            "workspaces::spi",
            "workspaces::team-redaction",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.practices;
