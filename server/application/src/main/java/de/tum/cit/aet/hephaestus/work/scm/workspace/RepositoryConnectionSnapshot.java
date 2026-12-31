package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import org.jspecify.annotations.Nullable;

/** The connection that an admin chose for a repository, or null for none. */
record RepositoryConnectionSnapshot(@Nullable Long connectionId) implements ConfigAuditSnapshot {}
