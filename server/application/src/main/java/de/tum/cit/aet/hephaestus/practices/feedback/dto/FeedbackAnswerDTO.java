package de.tum.cit.aet.hephaestus.practices.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackResolution;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The schema of {@code answer} on a staff feedback read, which is always null. It goes with that field. */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(deprecated = true, description = "Not sent: a staff feedback read says nothing of the developer's answer")
public record FeedbackAnswerDTO(
        @NonNull FeedbackResolution resolution,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Only for a disagreement, and only for 30 days after the developer gave it")
        @Nullable
        String comment,

        @NonNull Instant createdAt) {}
