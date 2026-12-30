package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record SourceOccurrenceDTO(
        @NonNull String kind,
        @NonNull Instant occurredAt,
        @Nullable Visible actor,
        @Nullable String text,
        @Nullable String path,
        @Nullable Integer line,
        @Nullable String threadId,
        @Nullable String decision,
        @Nullable String url) {
    public SourceOccurrenceDTO(String kind, Instant occurredAt, @Nullable Visible actor, @Nullable String text) {
        this(kind, occurredAt, actor, text, null, null, null, null, null);
    }
}
