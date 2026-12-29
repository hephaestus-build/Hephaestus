package de.tum.cit.aet.hephaestus.work.scm.domain.repository;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
@Schema(description = "Information about a git repository")
public record RepositoryInfoDTO(
        @NonNull @Schema(description = "Unique identifier of the repository")
        Long id,

        @NonNull ProviderReference reference,
        @Nullable String description,
        @Nullable List<LabelInfoDTO> labels,
        @NonNull Boolean hiddenFromContributions) {
    /** Reading labels is only safe on a page that loaded them within the workspace scope. */
    public static RepositoryInfoDTO from(
            Repository repository, ScmReferences.Page page, boolean includeLabels, boolean hidden) {
        var reference = page.repository(
                repository.getProviderId(), repository.getId(), repository.getNameWithOwner(), repository.getHtmlUrl());
        var labels = includeLabels
                ? repository.getLabels().stream()
                        .map(label -> LabelInfoDTO.fromLabel(label, page, false))
                        .toList()
                : null;
        return new RepositoryInfoDTO(repository.getId(), reference, repository.getDescription(), labels, hidden);
    }
}
