/**
 * Account notifications and their transports, distinct from provider integrations and practice
 * feedback delivery. Domain-event listeners live here; SMTP, templates and admin verification live
 * in {@code email}. ADR 0098 owns the delivery, privacy and expiration policy.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Notifications",
        allowedDependencies = {
            "accounts::access",
            "accounts::auth-spi",
            "accounts::current-account",
            "accounts::event",
            "accounts::identity",
            "accounts::people",
            "context::actions",
            "context::connection",
            "context::contract",
            "context::spi",
            "organizations::contract",
            "platform::audited",
            "platform::events",
            "platform::person-data",
            "platform::ratelimit",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::web",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.notifications;
