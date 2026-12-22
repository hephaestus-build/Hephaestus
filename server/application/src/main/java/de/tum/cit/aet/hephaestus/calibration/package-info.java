/** The comparison of candidates and its report. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Calibration",
        allowedDependencies = {
            "accounts::access",
            "accounts::audited",
            "accounts::auth-spi",
            "accounts::auth-types",
            "accounts::mcp-spi",
            "accounts::person-data",
            "platform::errors",
            "platform::runtime",
            "practices::model",
            "practices::spi",
            "reviews::admission",
            "reviews::review",
            "reviews::spi",
            "work::evidence",
            "work::framework",
            "work::spi",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.calibration;
