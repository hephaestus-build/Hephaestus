package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record AdmittedWorkItemDTO(
        @NonNull String id,
        @NonNull String kind,
        @NonNull Visible reference,
        @Nullable Instant lastActivityAt,
        @Nullable String lastActivityKind) {
    AdmittedWorkItemDTO linked() {
        return new AdmittedWorkItemDTO(id, kind, reference.withItemId(id), lastActivityAt, lastActivityKind);
    }
}
