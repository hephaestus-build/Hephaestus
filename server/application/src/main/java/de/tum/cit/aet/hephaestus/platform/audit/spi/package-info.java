/**
 * Values and queries for the settings history. Callers supply their own
 * {@link de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot} records to
 * {@link de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog}. This keeps redaction at the source.
 */
@org.springframework.modulith.NamedInterface("auditlog")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.platform.audit.spi;
