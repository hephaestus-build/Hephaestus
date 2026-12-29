package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor.Words;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersionScheme;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import org.jspecify.annotations.NonNull;

public record WorkOptionsDTO(@NonNull List<WorkOptionDTO> kinds) {
    public record WorkOptionDTO(
            @NonNull String kind,
            @NonNull IntegrationKind provider,
            @NonNull List<ProviderReference> sources,
            @NonNull String group,
            @NonNull WorkNounDTO name,
            @NonNull WorkNounDTO part,
            @NonNull List<WorkEventDTO> events,
            @NonNull List<AboutRole> roles,
            @NonNull List<String> peopleRoles,
            @NonNull List<CopyCapability> onWork) {}

    public record WorkNounDTO(@NonNull String one, @NonNull String many) {
        static WorkNounDTO from(Words words) {
            return new WorkNounDTO(words.one(), words.many());
        }
    }

    public record WorkEventDTO(
            @NonNull String key,
            @NonNull String label,
            @NonNull ItemVersionScheme versionScheme) {}
}
