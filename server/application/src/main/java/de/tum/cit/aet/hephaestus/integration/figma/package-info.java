/**
 * Figma and FigJam as hosts of team work. The plugin reads the file for the selection it submits
 * (ADR 0165, ADR 0166). The REST client has no role in that capture.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Integration · Figma",
        allowedDependencies = {"core", "accounts::auth-spi", "core::runtime", "integration.core::spi", "work::spi"})
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.integration.figma;
