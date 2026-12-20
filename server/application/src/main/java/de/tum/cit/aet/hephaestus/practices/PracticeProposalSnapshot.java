package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;

public record PracticeProposalSnapshot(int versionNumber, boolean dismissed) implements ConfigAuditSnapshot {}
