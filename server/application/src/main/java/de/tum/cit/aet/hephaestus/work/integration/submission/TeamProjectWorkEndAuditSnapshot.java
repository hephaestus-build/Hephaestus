package de.tum.cit.aet.hephaestus.work.integration.submission;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditSnapshot;
import java.time.LocalDate;

/** A team project's work end on the audit trail. It names no person. */
record TeamProjectWorkEndAuditSnapshot(LocalDate endsOn) implements ConfigAuditSnapshot {}
