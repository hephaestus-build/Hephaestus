package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditSnapshot;

/**
 * A team project on the audit trail. It names no member: an account's erasure rewrites no subject of this kind. The
 * count tells one membership change from the state before it.
 */
record TeamProjectAuditSnapshot(String name, int memberCount) implements ConfigAuditSnapshot {}
