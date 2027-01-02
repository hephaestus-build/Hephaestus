package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What a list or a link shows of an issue or a change.
 *
 * @param title null while only another object told of the work
 * @param hidden whether the tool lets only some readers see it
 * @param erased whether an erasure took the author and their words off the work
 * @param revision the last commit of a change
 */
public record StoredSource(
        long id,
        ItemKind kind,
        long repositoryId,
        int number,
        @Nullable String title,
        @Nullable String url,
        @Nullable Boolean draft,
        boolean deleted,
        boolean hidden,
        boolean erased,
        @Nullable Instant createdAt,
        @Nullable Instant updatedAt,
        @Nullable Instant mergedAt,
        @Nullable String revision) {}
