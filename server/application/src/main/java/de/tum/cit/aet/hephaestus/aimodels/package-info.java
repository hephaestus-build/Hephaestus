/**
 * Permission and metering of model calls.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "AI Models",
        allowedDependencies = {
            "accounts::access",
            "accounts::audited",
            "accounts::auth-ratelimit",
            "accounts::auth-spi",
            "accounts::auth-types",
            "accounts::auditlog",
            "accounts::person-data",
            "agentruns",
            "agentruns::catalog",
            "agentruns::gateway",
            "agentruns::proxy",
            "agentruns::run-call",
            "agentruns::run-model",
            "agentruns::run-personal",
            "agentruns::runs",
            "agentruns::sandbox",
            "agentruns::spi",
            "platform::cache",
            "platform::errors",
            "platform::evaluation",
            "platform::http",
            "platform::logging",
            "platform::persistence",
            "platform::time",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::web",
            "workspaces",
            "workspaces::authority",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::contract",
            "workspaces::events",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.aimodels;
