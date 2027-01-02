package de.tum.cit.aet.hephaestus.reviews.checks.history.dto;

import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProfileChangeDirection;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProfileChangeResolvedBy;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProfileChangeType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "profile", propagate = false)
public record ProfileChangeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ProfileChangeType type,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant at,

        @Nullable String practiceSlug,

        @Nullable String practiceName,

        @Nullable String groupSlug,

        @Nullable String groupName,

        @Nullable String from,

        @Nullable String to,

        @Nullable ProfileChangeDirection direction,

        @Nullable UUID feedbackId,

        @Nullable ProfileChangeResolvedBy resolvedBy,

        @Nullable Integer cleanNeeded,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ItemRefDTO> evidence) {
    public ProfileChangeDTO {
        evidence = List.copyOf(evidence);
    }
}
