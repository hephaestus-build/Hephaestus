/** The Apollon adapter for submitted team models (ADR 0165). */
@org.springframework.modulith.ApplicationModule(
        displayName = "Integration · Apollon",
        allowedDependencies = {"core::runtime", "core::web", "integration.core::spi"})
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.integration.apollon;
