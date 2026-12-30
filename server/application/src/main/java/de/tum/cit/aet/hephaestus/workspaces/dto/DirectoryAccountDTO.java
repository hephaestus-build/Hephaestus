package de.tum.cit.aet.hephaestus.workspaces.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record DirectoryAccountDTO(
        @NonNull String id,
        @Nullable String displayName,
        @Nullable String avatarUrl,
        @NonNull List<ProviderReference> identities) {}
