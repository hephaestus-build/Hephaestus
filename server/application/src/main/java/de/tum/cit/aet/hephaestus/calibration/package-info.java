/** Trials of practice versions on real work. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Calibration",
        allowedDependencies = {
            "aimodels::runtime",
            "agentruns::run-model",
            "practices::version",
            "workspaces::spi",
            "workspaces::contract",
            "accounts::access",
            "accounts::audited",
            "accounts::auth-spi",
            "accounts::identity",
            "accounts::mcp-spi",
            "accounts::person-data",
            "platform::errors",
            "platform::runtime",
            "platform::security",
            "platform::web",
            "practices::contract",
            "practices::practice",
            "practices::spi",
            "reviews::admission",
            "reviews::review",
            "reviews::spi",
            "work::evidence",
            "work::registry",
            "work::spi",
            "workspaces::authorization",
            "workspaces::context",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.calibration;
