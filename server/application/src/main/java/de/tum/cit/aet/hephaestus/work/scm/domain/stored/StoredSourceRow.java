package de.tum.cit.aet.hephaestus.work.scm.domain.stored;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The columns by which the query of a tool answers a {@link StoredSource}. */
public interface StoredSourceRow {
    long getId();

    String getKind();

    long getRepositoryId();

    @Nullable
    Long getChangeId();

    int getNumber();

    @Nullable
    String getTitle();

    @Nullable
    String getUrl();

    boolean getDraft();

    boolean getDeleted();

    boolean getHidden();

    boolean getErased();

    @Nullable
    Instant getCreatedAt();

    @Nullable
    Instant getUpdatedAt();

    @Nullable
    Instant getMergedAt();

    @Nullable
    String getRevision();

    default StoredSource source() {
        return new StoredSource(
                getId(),
                new ItemKind(getKind()),
                getRepositoryId(),
                getChangeId(),
                getNumber(),
                getTitle(),
                getUrl(),
                getDraft(),
                getDeleted(),
                getHidden(),
                getErased(),
                getCreatedAt(),
                getUpdatedAt(),
                getMergedAt(),
                getRevision());
    }
}
