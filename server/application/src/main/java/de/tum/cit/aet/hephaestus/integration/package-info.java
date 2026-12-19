@org.springframework.modulith.ApplicationModule(
        displayName = "Integration Identity",
        allowedDependencies = {
            "accounts::auth-reference",
            "accounts::auth-spi",
            "core::person-data",
            "core::security",
            "integration.core::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.integration;
