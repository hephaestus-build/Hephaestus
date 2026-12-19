/** The comparison of candidates and its report. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Calibration",
        allowedDependencies = {
            "accounts::auth-spi",
            "accounts::auth-types",
            "core",
            "core::exception",
            "core::mcp-spi",
            "core::person-data",
            "core::runtime",
            "core::security",
            "integration.core::framework",
            "practices",
            "practices::model",
            "reviews",
            "reviews::admission",
            "reviews::integration-core-spi",
            "reviews::review",
            "reviews::spi",
            "work::evidence",
            "work::spi",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::integration-core-spi",
            "workspaces::practices-spi",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.calibration;
