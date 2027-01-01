/**
 * Shared Spring configuration. Other modules use its public configuration properties and executor names.
 * A configuration that belongs to one module stays with that module. ADR 0099 keeps this module closed.
 */
@org.springframework.modulith.NamedInterface("openapi")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.platform.web.openapi;
