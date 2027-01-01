package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;

/** Which projects a GitLab workspace follows, as the configuration audit records it. */
record ProjectSelectionAuditSnapshot(RepositorySelection projects) implements ConfigAuditSnapshot {}
