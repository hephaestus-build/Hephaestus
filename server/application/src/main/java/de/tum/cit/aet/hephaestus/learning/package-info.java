/**
 * Definitions and versions of practices.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Practices",
        allowedDependencies = {
            "accounts::access",
            "accounts::audited",
            "accounts::auditlog",
            "accounts::auth-dto",
            "accounts::auth-reference",
            "accounts::identity",
            "accounts::mcp-spi",
            "accounts::person-data",
            "ai::runtime",
            "context::evidence",
            "context::items",
            "context::registry",
            "context::spi",
            "organizations::authorization",
            "organizations::context",
            "organizations::contract",
            "organizations::spi",
            "organizations::workspaces",
            "platform::auditlog",
            "platform::errors",
            "platform::logging",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::web",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.learning;
