package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import org.jspecify.annotations.Nullable;

/**
 * The fields of an issue or a change that say where it is and which version it has. A check of many items reads only
 * these.
 *
 * @param change whether it is a change. The commits and the branch of an issue are null
 */
public record StoredRevision(
        long id,
        boolean change,
        @Nullable Long repositoryId,
        boolean deleted,
        @Nullable String base,
        @Nullable String head,
        @Nullable String sourceBranch,
        @Nullable String title,
        @Nullable String body) {}
