/**
 * Definitions and versions of practices.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Practices",
        allowedDependencies = {
            "aimodels::runtime",
            "accounts::access",
            "accounts::audited",
            "accounts::auth-dto",
            "accounts::auth-reference",
            "accounts::auditlog",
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
            "workspaces::contract",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.practices;
