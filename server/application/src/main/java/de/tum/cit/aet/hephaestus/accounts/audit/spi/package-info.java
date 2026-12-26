/**
 * Values and queries for the settings history. Callers supply their own
 * {@link de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot} records to
 * {@link de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog}. This keeps redaction at the source.
 */
@org.springframework.modulith.NamedInterface("config-audit-spi")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.accounts.audit.spi;
