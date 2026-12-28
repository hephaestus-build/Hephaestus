package de.tum.cit.aet.hephaestus.mentor.conversation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Feedback on a team review. The body and citations are absent when the evidence is unavailable. */
public record TeamEntryDTO(
        @NonNull UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED) long seq,
        @NonNull Instant createdAt,
        @NonNull Status status,

        @Schema(description = "Only when COMPOSED") @Nullable
        String body,

        @NonNull List<TeamCitationDTO> citations,
        @NonNull TeamAnswerUseDTO answerUse) {
    public TeamEntryDTO {
        citations = List.copyOf(citations);
        if (status != Status.COMPOSED
                && (body != null || !citations.isEmpty() || !answerUse.equals(TeamAnswerUseDTO.NONE)))
            throw new IllegalArgumentException("Only a composed message has content");
    }

    @Schema(name = "TeamMentorMessageStatus")
    public enum Status {
        COMPOSED,
        NOT_COMPOSED,
        STALE
    }

    /** One place in the work that a message cites. Every citation of a composed message is available. */
    public record TeamCitationDTO(
            @NonNull UUID observationId,
            @Nullable TeamAnchorDTO anchor,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean available) {}

    /** The element of a reviewed version that a citation opens. */
    public record TeamAnchorDTO(
            @NonNull UUID versionId,
            @Schema(requiredMode = RequiredMode.REQUIRED) int versionSequence,
            @NonNull UUID snapshotId,
            @NonNull String elementId,
            @NonNull String label) {}

    /** The number of distinct observations behind the feedback. */
    public record TeamAnswerUseDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) int observations) {
        public static final TeamAnswerUseDTO NONE = new TeamAnswerUseDTO(0);
    }
}
