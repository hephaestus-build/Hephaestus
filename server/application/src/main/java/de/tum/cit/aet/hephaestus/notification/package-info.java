/**
 * Account notifications and their transports, distinct from provider integrations and practice
 * feedback delivery. Domain-event listeners live here; SMTP, templates and admin verification live
 * in {@code email}. ADR 0044 owns the delivery, privacy and expiration policy.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Notification",
        allowedDependencies = {
            "config",
            "core",
            "core::action",
            "core::auth-ratelimit",
            "core::auth-spi",
            "core::current-account",
            "core::event",
            // The retry selection and the gauges read the publication registry that core owns.
            "core::publication",
            "core::person-data",
            "core::runtime",
            "core::web",
            "integration.core",
            "integration.core::events",
            "integration.core::spi",
            "productfeedback::notification",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.notification;
