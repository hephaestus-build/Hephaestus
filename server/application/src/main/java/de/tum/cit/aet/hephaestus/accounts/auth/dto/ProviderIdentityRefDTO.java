package de.tum.cit.aet.hephaestus.accounts.auth.dto;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import org.jspecify.annotations.NonNull;

public record ProviderIdentityRefDTO(@NonNull ProviderReference reference) {}
