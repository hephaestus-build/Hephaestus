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
            "operations::research-spi",
            "platform::errors",
            "platform::logging",
            "platform::runtime",
            "platform::tenancy",
            "platform::web",
            "work::evidence",
            "work::framework",
            "work::items",
            "work::spi",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::events",
            "workspaces::review",
            "workspaces::spi",
            "workspaces::team-redaction",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.practices;
