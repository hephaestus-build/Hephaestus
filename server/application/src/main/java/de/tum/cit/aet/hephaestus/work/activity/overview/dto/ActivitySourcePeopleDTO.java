package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import org.jspecify.annotations.NonNull;

public record ActivitySourcePeopleDTO(
        @NonNull ProviderReference source, @NonNull ActivityPeopleDTO people) {}
