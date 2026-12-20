package de.tum.cit.aet.hephaestus.work.submission;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import java.time.LocalDate;

/** A workspace's default project end on the audit trail. It names no person. */
record TeamWorkRetentionAuditSnapshot(LocalDate defaultProjectEndsOn) implements ConfigAuditSnapshot {}
