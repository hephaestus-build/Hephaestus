package de.tum.cit.aet.hephaestus.reviews.review;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "review", propagate = false)
public record SavedCaseDTO(
        @NonNull UUID caseRef,
        @NonNull String practiceId,
        @NonNull String itemId,
        @NonNull String itemVersion,
        @NonNull Instant capturedAt,
        @NonNull Instant expiresAt,
        @NonNull List<String> limitations,
        @Nullable String note,
        @Nullable Instant noteEditedAt) {}
