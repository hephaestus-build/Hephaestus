package de.tum.cit.aet.hephaestus.work.integrations.github.team;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record TeamRootDTO(
        @NonNull Long id,
        @NonNull ProviderReference reference,
        @NonNull String kind,
        @NonNull String path,
        @NonNull String host,
        @NonNull Long providerId,
        @NonNull Long connectionId,
        @NonNull Long nativeId,
        @Nullable Instant lastSyncAt,
        @Nullable String webUrl,
        @Nullable String membershipUrl,
        @NonNull List<TeamRosterMemberDTO> roster) {}
