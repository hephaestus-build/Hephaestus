package de.tum.cit.aet.hephaestus.work.integrations.github.repository;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
@Schema(description = "Information about a git repository")
public record RepositoryInfoDTO(
        @NonNull @Schema(description = "Unique identifier of the repository")
        Long id,

        @NonNull ProviderReference reference,
        @Nullable String description) {
    public static RepositoryInfoDTO from(Repository repository, ScmReferences.Page page) {
        var reference = page.repository(
                repository.getProviderId(), repository.getId(), repository.getNameWithOwner(), repository.getHtmlUrl());
        return new RepositoryInfoDTO(repository.getId(), reference, repository.getDescription());
    }
}
