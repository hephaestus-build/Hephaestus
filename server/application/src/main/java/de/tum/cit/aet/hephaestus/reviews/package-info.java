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
            "accounts::identity",
            "accounts::mcp-spi",
            "accounts::people",
            "accounts::person-data",
            "actions::action",
            "actions::spi",
            "ai",
            "ai::catalog",
            "ai::contract",
            "ai::drafts",
            "ai::gateway",
            "ai::run-model",
            "ai::runtime",
            "ai::sandbox",
            "ai::spi",
            "connections::connection",
            "connections::integrations",
            "connections::spi",
            "platform::counts",
            "platform::egress",
            "platform::errors",
            "platform::evaluation",
            "platform::events",
            "platform::logging",
            "platform::metrics",
            "platform::persistence",
            "platform::provider",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::time",
            "platform::web",
            "practices::contract",
            "practices::group-ref",
            "practices::practice",
            "practices::spi",
            "practices::version",
            "work::contract",
            "work::evidence",
            "work::evidence-capture",
            "work::items",
            "work::registry",
            "work::spi",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::contract",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.reviews;
