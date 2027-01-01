package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;

public record PracticeProposalSnapshot(int versionNumber, boolean dismissed) implements ConfigAuditSnapshot {}
