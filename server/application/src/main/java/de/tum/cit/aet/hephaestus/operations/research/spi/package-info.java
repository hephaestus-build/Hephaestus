/**
 * The contract of the research export. Instance reads one workspace's research rows through it, and each owner of
 * those rows implements its part (ADR 0192).
 */
@org.springframework.modulith.NamedInterface("research-spi")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.operations.research.spi;
