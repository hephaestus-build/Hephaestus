package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.AnswerSourceKind;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.NonNull;

/**
 * One source that an answer read, checked again at each read. It names no words of the source, so a forgotten source
 * leaves only its kind behind.
 */
@Schema(description = "One source that Hephaestus read for an answer, and whether the person can still see it")
public record ConversationAnswerRefDTO(
        @NonNull AnswerSourceKind kind,

        @Schema(
                description = "False once the source is gone or the person can no longer see it. A goal stays"
                        + " available through an edit, and only Forget makes it unavailable.",
                requiredMode = RequiredMode.REQUIRED)
        boolean available) {}
