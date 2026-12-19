/**
 * Permission and metering of model calls.
 *
 * <p>Open while it shares a cycle with Mentor and Reviews (ADR 0188).
 *
 * <p>The target map of ADR 0188 has no dependency on Mentor and Reviews. Remove these grants with their last callers.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "AI Models",
        type = org.springframework.modulith.ApplicationModule.Type.OPEN,
        allowedDependencies = {
            "accounts::auth-ratelimit",
            "accounts::auth-spi",
            "accounts::auth-types",
            "agentruns",
            "agentruns::catalog",
            "agentruns::gateway",
            "agentruns::runs",
            "agentruns::sandbox",
            "agentruns::integration-core-spi",
            "agentruns::proxy",
            "agentruns::run-call",
            "agentruns::run-model",
            "agentruns::run-personal",
            "agentruns::spi",
            "core",
            "core::auth-spi",
            "core::authority",
            "core::config-audit-spi",
            "core::exception",
            "core::person-data",
            "core::proxy",
            "core::runtime",
            "core::security",
            "core::web",
            "mentor",
            "mentor::conversation",
            "mentor::conversation-spi",
            "mentor::conversation-turn",
            "mentor::spi",
            "observability",
            "reviews",
            "reviews::review",
            "reviews::spi",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.aimodels;
