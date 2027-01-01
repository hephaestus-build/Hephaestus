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
            "accounts::auditlog",
            "accounts::auth-dto",
            "accounts::auth-reference",
            "accounts::auth-spi",
            "accounts::auth-types",
            "accounts::current-account",
            "accounts::identity",
            "accounts::mcp-spi",
            "accounts::people",
            "ai",
            "ai::catalog",
            "ai::contract",
            "ai::drafts",
            "ai::gateway",
            "ai::run-model",
            "ai::runtime",
            "ai::spi",
            "context::action",
            "context::connection",
            "context::contract",
            "context::evidence",
            "context::evidence-capture",
            "context::integrations",
            "context::items",
            "context::registry",
            "context::spi",
            "learning::contract",
            "learning::group-ref",
            "learning::practice",
            "learning::spi",
            "learning::version",
            "organizations::authorization",
            "organizations::context",
            "organizations::contract",
            "organizations::spi",
            "organizations::workspaces",
            "platform::auditlog",
            "platform::counts",
            "platform::egress",
            "platform::errors",
            "platform::evaluation",
            "platform::events",
            "platform::logging",
            "platform::metrics",
            "platform::persistence",
            "platform::person-data",
            "platform::provider",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::time",
            "platform::web",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.reviews;
