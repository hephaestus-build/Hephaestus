/** Evaluation. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Evaluation",
        allowedDependencies = {
            "accounts::access",
            "accounts::auth-spi",
            "accounts::identity",
            "accounts::mcp-spi",
            "ai::run-model",
            "ai::runtime",
            "context::evidence",
            "context::registry",
            "context::spi",
            "learning::contract",
            "learning::practice",
            "learning::spi",
            "learning::version",
            "organizations::authorization",
            "organizations::context",
            "organizations::spi",
            "platform::audited",
            "platform::errors",
            "platform::evaluation",
            "platform::person-data",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::time",
            "platform::web",
            "reviews::review",
            "reviews::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.evaluation;
