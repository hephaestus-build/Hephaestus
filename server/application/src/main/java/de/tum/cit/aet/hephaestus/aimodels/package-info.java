/**
 * Permission and metering of model calls.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "AI Models",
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
            "observability",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.aimodels;
