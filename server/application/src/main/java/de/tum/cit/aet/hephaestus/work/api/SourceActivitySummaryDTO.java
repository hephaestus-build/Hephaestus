package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record SourceActivitySummaryDTO(
        @NonNull SourceActivityPeriodDTO current, @Nullable SourceActivityPeriodDTO previous) {
    public record SourceActivityPeriodDTO(
            @NonNull Instant from,
            @NonNull Instant to,
            @NonNull List<SourceActivityCountDTO> counts) {}

    public record SourceActivityCountDTO(
            @NonNull Origin origin,
            @NonNull LocalDate day,
            @NonNull String kind,
            @NonNull Long count) {}
}
