package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A position belongs to the revision that the provider reported. It need not be the current head. */
public record WorkDiscussionsDTO(
        @NonNull Boolean partial, @NonNull List<WorkReviewThreadDTO> threads) {
    public record WorkReviewThreadDTO(
            @NonNull String id,
            @Nullable Boolean resolved,
            @Nullable Boolean outdated,
            @Nullable WorkAnchorDTO anchor,
            @NonNull List<WorkReplyDTO> comments) {}

    public record WorkAnchorDTO(
            @NonNull String path,
            @NonNull String sha,
            @NonNull WorkAnchorSide side,
            @NonNull Integer line,
            @Nullable Integer startLine,
            @NonNull Boolean original) {
        public enum WorkAnchorSide {
            LEFT,
            RIGHT
        }
    }

    public record WorkReplyDTO(
            @NonNull String id,
            @Nullable ProviderReference author,
            @NonNull Instant createdAt,
            @NonNull String body,
            @Nullable String url) {}
}
