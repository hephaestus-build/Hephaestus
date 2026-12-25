package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record ActivityPersonDTO(
        @NonNull UserInfoDTO person,
        @NonNull ActivityContributorKind kind,
        @NonNull ActivityCountsDTO counts,
        @Nullable Instant firstContributionAt,

        @Nullable @Schema(description = "The latest activity in the range; only people have it")
        ActivityLastWorkDTO lastWork,

        @NonNull List<ActivitySparklineWeekDTO> weeks) {}
