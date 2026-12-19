/** Authorized effects and the reconciliation of their receipts. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Delivery",
        allowedDependencies = {
            "accounts::auth-ratelimit",
            "accounts::auth-spi",
            "config",
            "connections",
            "connections::events",
            "core",
            "core::action",
            "core::auth-spi",
            "core::current-account",
            "core::event",
            "core::person-data",
            "core::publication",
            "core::runtime",
            "core::web",
            "integration.core",
            "integration.core::spi",
            "work::evidence",
            "work::items",
            "work::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.delivery;
