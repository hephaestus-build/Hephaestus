/** What a workspace wants people to learn: outcomes, activities and resources, such as practices. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Learning",
        allowedDependencies = {
            "accounts::access",
            "accounts::auth-dto",
            "accounts::auth-reference",
            "accounts::identity",
            "accounts::mcp-spi",
            "context::contract",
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
