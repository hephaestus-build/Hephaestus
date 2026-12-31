package de.tum.cit.aet.hephaestus.work.scm.domain.stored;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The columns by which the query of a tool answers a {@link StoredSource}, in its order. */
public record StoredSourceRow(
        long id,
        String kind,
        long repositoryId,
        @Nullable Long changeId,
        int number,
        @Nullable String title,
        @Nullable String url,
        boolean draft,
        boolean deleted,
        boolean hidden,
        boolean erased,
        @Nullable Instant createdAt,
        @Nullable Instant updatedAt,
        @Nullable Instant mergedAt,
        @Nullable String revision) {
    public StoredSource source() {
        return new StoredSource(
                id,
                new ItemKind(kind),
                repositoryId,
                changeId,
                number,
                title,
                url,
                draft,
                deleted,
                hidden,
                erased,
                createdAt,
                updatedAt,
                mergedAt,
                revision);
    }
}
