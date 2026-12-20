/**
 * Shared integration lifecycle, events and item contracts. Provider adapters consume this module;
 * its code cannot depend on provider implementations.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Integration · Core",
        type = org.springframework.modulith.ApplicationModule.Type.OPEN,
        allowedDependencies = {
            "core",
            "work::spi",
            "delivery::integration-core-spi",
            "connections::spi",
            "workspaces::integration-core-spi",
            "core::auth-spi",
            "core::authority-spi",
            "core::config-audit-spi",
            "core::current-account",
            "core::event",
            "core::exception",
            "core::logging",
            "core::person-data",
            "core::restore-barrier",
            "core::runtime",
            "core::security",
            "core::silent-mode",
            "core::web",
            "core::webhook",
            "work::evidence",
            "work::evidence-capture",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::dto",
            "workspaces::events",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.connections.connection;
