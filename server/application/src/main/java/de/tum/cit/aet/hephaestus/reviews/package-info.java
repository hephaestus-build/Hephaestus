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
            "accounts::people",
            "accounts::auth-types",
            "accounts::auditlog",
            "accounts::identity",
            "accounts::mcp-spi",
            "accounts::person-data",
            "agentruns",
            "agentruns::catalog",
            "agentruns::contract",
            "agentruns::gateway",
            "agentruns::run-model",
            "agentruns::runs",
            "agentruns::sandbox",
            "agentruns::spi",
            "aimodels::runtime",
            "connections::connection",
            "connections::integrations",
            "connections::spi",
            "actions::spi",
            "platform::counts",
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
            "practices::version",
            "practices::spi",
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
