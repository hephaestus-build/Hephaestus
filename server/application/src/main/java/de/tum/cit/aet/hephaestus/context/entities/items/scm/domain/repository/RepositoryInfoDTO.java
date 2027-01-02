package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.repository;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
@Schema(description = "Information about a git repository")
public record RepositoryInfoDTO(
        @NonNull @Schema(description = "Unique identifier of the repository")
        Long id,

        @NonNull ProviderReference reference,
        @Nullable String description) {}
