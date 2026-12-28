package de.tum.cit.aet.hephaestus.reviews.profile.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

public record OwnWorkFeedbackLinkDTO(
        @NonNull Long workId,
        @NonNull @Schema(pattern = "^[1-9][0-9]*$") String itemId) {}
