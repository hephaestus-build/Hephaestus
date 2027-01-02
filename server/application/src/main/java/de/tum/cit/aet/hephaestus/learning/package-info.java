/** What a workspace wants people to learn: competencies, activities, practices and their goals. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Learning",
        allowedDependencies = {
            "accounts::access",
            "accounts::auth-dto",
            "accounts::auth-reference",
            "accounts::identity",
            "accounts::mcp-spi",
            "context::contract",
            "context::evidence",
            "context::integrations",
            "context::items",
            "context::registry",
            "context::spi",
            "organizations::authorization",
            "organizations::context",
            "organizations::contract",
            "organizations::spi",
            "organizations::workspaces",
            "platform::audited",
            "platform::auditlog",
            "platform::errors",
            "platform::logging",
            "platform::person-data",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::web",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.learning;
