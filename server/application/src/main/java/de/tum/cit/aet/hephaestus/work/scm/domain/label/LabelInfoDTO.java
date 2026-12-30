package de.tum.cit.aet.hephaestus.work.scm.domain.label;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Information about a label from a repository")
public record LabelInfoDTO(
        @NonNull @Schema(description = "Unique identifier of the label")
        Long id,

        @NonNull ProviderReference reference,
        @NonNull String color,
        @Nullable RepositoryInfoDTO repository) {
    public static LabelInfoDTO fromLabel(Label label, ScmReferences.Page page, boolean includeRepository) {
        var repository = label.getRepository();
        var info = repository != null && repository.getProviderId().equals(label.getProviderId())
                ? RepositoryInfoDTO.from(repository, page, false, false)
                : null;
        return of(label.getId(), label.getName(), label.getColor(), info, includeRepository);
    }

    public static LabelInfoDTO of(
            long id, String name, String color, @Nullable RepositoryInfoDTO info, boolean includeRepository) {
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
        return new LabelInfoDTO(id, reference, color, includeRepository ? info : null);
    }
}
