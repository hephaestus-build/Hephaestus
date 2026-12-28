package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReasonCountDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

record MentoringDeliverySummary(
        Instant from,
        Instant to,

        @Schema(description = "Private feedback sent in the period. Null means fewer than five.") @Nullable
        Long sent,

        @Schema(description = "Private feedback withheld or failed in the period. Null means fewer than five.")
        @Nullable
        Long withheld,

        List<ReasonCountDTO> openFailures) {}
