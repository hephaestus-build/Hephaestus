package de.tum.cit.aet.hephaestus.reviews.groupdetail;

import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileReviewDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

public record WorkPageDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetPageDTO<ProfileReviewDTO> reviews,
        @Nullable String state,
        @Nullable Author author) {
    public record Author(
            String login, String name, @Nullable String avatarUrl) {}
}
