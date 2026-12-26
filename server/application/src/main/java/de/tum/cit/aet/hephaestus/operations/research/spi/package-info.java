/**
 * The contract of the research export. Reviews and the Mentor implement it, and Instance reads their research rows of
 * one workspace through it (ADR 0192).
 */
@org.springframework.modulith.NamedInterface("research-spi")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.operations.research.spi;
