/**
 * Definitions and versions of practices.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Practices",
        allowedDependencies = {
            "core",
            "workspaces::review",
            "workspaces::practices-spi",
            "core::action",
            "accounts::auth-dto",
            "accounts::auth-reference",
            "accounts::auth-types",
            "core::config-audit-spi",
            "core::current-account",
            "core::event",
            "core::exception",
            "core::logging",
            "core::mcp-spi",
            "core::person-data",
            // Feedback is signed when it is prepared: its provenance record (EU AI Act Art. 50(2)).
            "core::provenance",
            "core::runtime",
            "core::security",
            "core::silent-mode",
            "core::team-redaction",
            "core::time",
            "core::web",
            "work::evidence",
            "work::evidence-capture",
            "integration.core::framework",
            "work::items",
            // An event review counts a stored record that it cannot read on the review refusal meter.
            "integration.core::review-metrics",
            "integration.core::spi",
            "work::spi",
            "workspaces::integration-core-spi",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::events",
            "workspaces::settings",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.practices;
