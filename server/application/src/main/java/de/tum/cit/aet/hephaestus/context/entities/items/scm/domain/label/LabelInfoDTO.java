package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.label;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.repository.RepositoryInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Information about a label from a repository")
public record LabelInfoDTO(
        @NonNull @Schema(description = "Unique identifier of the label")
        Long id,

        @NonNull ProviderReference reference,
        @NonNull String color) {
    public static LabelInfoDTO of(long id, String name, String color, @Nullable RepositoryInfoDTO info) {
        ProviderReference reference = ProviderReference.UNAVAILABLE;
        if (info != null && info.reference() instanceof ProviderReference.Visible place)
            reference = new ProviderReference.Visible(
                    "AVAILABLE",
                    Long.toString(id),
                    "scm.label",
                    place.origin(),
                    new ProviderReference.Noun("label", "labels"),
                    null,
                    name,
                    null,
                    null,
                    null,
                    null,
                    null,
                    place.asPlace());
        return new LabelInfoDTO(id, reference, color);
    }
}
