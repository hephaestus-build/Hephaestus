package de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;

/** The stopped GitLab project whose kept work an admin removed, as the configuration audit records it. */
record StoppedProjectWorkAuditSnapshot(long gitlabProjectId) implements ConfigAuditSnapshot {}
