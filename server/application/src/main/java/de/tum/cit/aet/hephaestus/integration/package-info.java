@org.springframework.modulith.ApplicationModule(
        displayName = "Integration Identity",
        allowedDependencies = {
            "accounts::auth-reference",
            "core::person-data",
            "core::security",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.integration;
