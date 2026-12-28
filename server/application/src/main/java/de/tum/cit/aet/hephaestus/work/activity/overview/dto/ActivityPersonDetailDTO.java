package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record ActivityPersonDetailDTO(
        @NonNull Instant from,
        @NonNull Instant to,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean comparisonAvailable,
        @NonNull UserInfoDTO person,
        @NonNull ActivityContributorKind kind,
        @NonNull ActivityCountsDTO counts,
        @Nullable Instant firstContributionAt,
        @NonNull ActivityBreakdownDTO breakdown,
        @NonNull List<ActivityWeekDTO> weeks,
        @NonNull List<ActivityRepositoryCountsDTO> repositories) {}
