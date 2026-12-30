package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record OwnActivitySourceDTO(
        @NonNull ProviderReference source,
        @NonNull ActivityPersonDetailDTO current,
        @Nullable ActivityPersonDetailDTO previous,
        @NonNull OpenWorkDTO openWork) {}
