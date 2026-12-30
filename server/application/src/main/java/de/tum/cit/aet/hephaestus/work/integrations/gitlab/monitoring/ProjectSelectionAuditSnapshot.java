package de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;

/** Which projects a GitLab workspace follows, as the configuration audit records it. */
record ProjectSelectionAuditSnapshot(RepositorySelection projects) implements ConfigAuditSnapshot {}
