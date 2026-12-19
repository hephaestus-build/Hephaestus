/**
 * Admission, findings and trial results.
 *
 * <p>Open while it shares a cycle with Agent Runs, AI Models and Mentor (ADR 0188).
 *
 * <p>The target map of ADR 0188 has no dependency on AI Models, Delivery and Mentor. Remove these grants with their
 * last callers.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Reviews",
        type = org.springframework.modulith.ApplicationModule.Type.OPEN,
        allowedDependencies = {
            "accounts::auth-dto",
            "accounts::auth-reference",
            "accounts::auth-spi",
            "accounts::auth-types",
            "agentruns",
            "agentruns::integration-core-spi",
            "agentruns::proxy",
            "agentruns::run-model",
            "agentruns::spi",
            "aimodels",
            "core",
            "core::authority",
            "core::config-audit-spi",
            "core::event",
            "core::exception",
            "core::lock",
            "core::logging",
            "core::mcp-spi",
            "core::person-data",
            "core::runtime",
            "core::security",
            "core::team-redaction",
            "core::time",
            "core::web",
            "delivery::integration-core-spi",
            "delivery::spi",
            "integration.core::events",
            "integration.core::framework",
            "integration.core::review-metrics",
            "integration.core::spi",
            "mentor",
            "mentor::practices-spi",
            "mentor::spi",
            "observability",
            "practices",
            "practices::model",
            "practices::spi",
            "work",
            "work::evidence",
            "work::evidence-capture",
            "work::items",
            "work::spi",
            "work::submission",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::integration-core-spi",
            "workspaces::practices-spi",
            "workspaces::review",
            "workspaces::settings",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.reviews;
