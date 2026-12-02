package de.tum.cit.aet.hephaestus.integration.submission;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditSnapshot;
import java.time.LocalDate;

/** A workspace's course end on the audit trail. It names no person. */
record TeamWorkRetentionAuditSnapshot(LocalDate courseEndsOn) implements ConfigAuditSnapshot {}
