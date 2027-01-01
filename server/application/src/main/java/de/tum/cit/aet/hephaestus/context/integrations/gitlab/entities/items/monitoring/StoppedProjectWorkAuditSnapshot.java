package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;

/** The stopped GitLab project whose kept work an admin removed, as the configuration audit records it. */
record StoppedProjectWorkAuditSnapshot(long gitlabProjectId) implements ConfigAuditSnapshot {}
