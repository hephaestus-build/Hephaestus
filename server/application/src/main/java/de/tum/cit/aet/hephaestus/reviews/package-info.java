/**
 * Admission, findings and trial results.
 *
 * <p>Each type that another module uses names its interface, without the types of its signatures: annotate a type with
 * {@code propagate = false} (ADR 0188).
 *
 * <p>The target map of ADR 0188 has no dependency on Delivery. Remove these grants with their last callers.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Reviews",
        allowedDependencies = {
            "accounts::access",
            "accounts::audited",
            "accounts::auth-dto",
            "accounts::auth-reference",
            "accounts::auth-spi",
            "accounts::auth-types",
            "accounts::config-audit-spi",
            "accounts::identity",
            "accounts::mcp-spi",
            "accounts::person-data",
            "agentruns",
            "agentruns::catalog",
            "agentruns::gateway",
            "agentruns::history",
            "agentruns::proxy",
            "agentruns::run-call",
            "agentruns::run-model",
            "agentruns::runs",
            "agentruns::sandbox",
            "agentruns::spi",
            "agentruns::stage-telemetry",
            "connections::outline-client",
            "connections::spi",
            "delivery::spi",
            "platform::cache",
            "platform::counts",
            "platform::errors",
            "platform::evaluation",
            "platform::events",
            "platform::locks",
            "platform::logging",
            "platform::metrics",
            "platform::persistence",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::time",
            "platform::web",
            "practices",
            "practices::model",
            "practices::spi",
            "work::evidence",
            "work::evidence-capture",
            "work::framework",
            "work::items",
            "work::spi",
            "workspaces",
            "workspaces::authority",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::event",
            "workspaces::review",
            "workspaces::settings",
            "workspaces::spi",
            "workspaces::team-redaction",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.reviews;
