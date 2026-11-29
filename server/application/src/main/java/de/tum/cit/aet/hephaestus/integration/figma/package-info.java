/**
 * Figma and FigJam as hosts of team work: the document that the Figma plugin captures, and how the server reads it
 * (ADR 0165, ADR 0166). The plugin, not the server, reads the file.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Integration · Figma",
        allowedDependencies = {"core::runtime", "integration.core::spi"})
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.integration.figma;
