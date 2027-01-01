package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import org.jspecify.annotations.Nullable;

/** The connection that an admin chose for a repository, or null for none. */
record RepositoryConnectionSnapshot(@Nullable Long connectionId) implements ConfigAuditSnapshot {}
