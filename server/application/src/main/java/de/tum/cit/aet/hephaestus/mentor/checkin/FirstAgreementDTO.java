package de.tum.cit.aet.hephaestus.mentor.checkin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Whether the person answered the choices that the conversation offers once, after a Helpful answer. */
@Schema(description = "Whether you saved or declined the choices that the conversation offers once")
public record FirstAgreementDTO(
        @Nullable
        @Schema(
                description = "When you last saved or declined the choices. Absent until then: the conversation offers"
                        + " them only while it is absent, and Our work opens them at any time.")
        Instant answeredAt) {}
