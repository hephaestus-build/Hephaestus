package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "review", propagate = false)
public record SavedCaseDTO(
        @NonNull UUID caseRef,
        @NonNull String itemId,
        @NonNull ProviderReference reference,
        @NonNull String itemVersion,
        @NonNull Instant capturedAt,
        @NonNull Instant expiresAt,
        @NonNull List<String> limitations,
        @Nullable String note,
        @Nullable Instant noteEditedAt) {
    /** For an admin who cannot open the work now: the case stays usable, without the title and link of the work. */
    public SavedCaseDTO withoutWork() {
        return new SavedCaseDTO(
                caseRef,
                itemId,
                ProviderReference.UNAVAILABLE,
                itemVersion,
                capturedAt,
                expiresAt,
                limitations,
                note,
                noteEditedAt);
    }
}
