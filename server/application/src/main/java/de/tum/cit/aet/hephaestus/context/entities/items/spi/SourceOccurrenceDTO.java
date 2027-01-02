package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** @param id names the entry among the occurrences of its work; null where the source gives none */
public record SourceOccurrenceDTO(
        @NonNull String kind,
        @NonNull Instant occurredAt,
        @Nullable Visible actor,
        @Nullable String text,
        @Nullable String path,
        @Nullable Integer line,
        @Nullable String threadId,
        @Nullable String decision,
        @Nullable String url,
        @Nullable String id) {
    public SourceOccurrenceDTO(
            String kind,
            Instant occurredAt,
            @Nullable Visible actor,
            @Nullable String text,
            @Nullable String path,
            @Nullable Integer line,
            @Nullable String threadId,
            @Nullable String decision,
            @Nullable String url) {
        this(kind, occurredAt, actor, text, path, line, threadId, decision, url, null);
    }

    public SourceOccurrenceDTO(String kind, Instant occurredAt, @Nullable Visible actor, @Nullable String text) {
        this(kind, occurredAt, actor, text, null, null, null, null, null, null);
    }
}
