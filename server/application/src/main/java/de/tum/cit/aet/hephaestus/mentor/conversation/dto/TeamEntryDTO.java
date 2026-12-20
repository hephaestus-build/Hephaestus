package de.tum.cit.aet.hephaestus.mentor.conversation.dto;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestionAnswers.AnswerState;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * One message of a team review's discussion. {@code member} holds a member's message and {@code mentor} Hephaestus's,
 * and {@code kind} says which one is present. The shape is flat on purpose: the generated web client converts
 * {@code createdAt} to a date only outside a union.
 */
public record TeamEntryDTO(
        @NonNull UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED) long seq,
        @NonNull TeamMessageKind kind,
        @NonNull Instant createdAt,

        @Schema(description = "Only for the kind MEMBER") @Nullable
        TeamMemberPartDTO member,

        @Schema(description = "Only for the kinds REVIEW_FEEDBACK and ANSWER") @Nullable
        TeamMentorPartDTO mentor) {

    public TeamEntryDTO {
        if ((member != null) != (kind == TeamMessageKind.MEMBER)
                || (mentor != null) == (kind == TeamMessageKind.MEMBER))
            throw new IllegalArgumentException("An entry holds the part of its kind and no other");
    }

    /**
     * A member's message. The message of an erased member, or one that its author took back, is {@code deleted}: it has
     * no author and no text, and nothing shows it as anyone's.
     */
    public record TeamMemberPartDTO(
            @Nullable TeamAuthorDTO author,
            @Nullable String text,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean deleted,

            @Schema(
                    description = "WAITING while Hephaestus can still answer the question, NOT_ANSWERED when no answer"
                            + " comes. Absent once the answer is in the discussion, for a question without a request, and for a"
                            + " message that is not a question")
            @Nullable
            AnswerState answerState) {
        public TeamMemberPartDTO {
            if (deleted && (author != null || text != null || answerState != null))
                throw new IllegalArgumentException("A deleted message has no author, no text and no answer state");
        }
    }

    /**
     * Hephaestus's message. {@code STALE} names no cause: something it rests on is gone, or this reader may not read
     * it. It then has no body, citations, choice or revisits, and its list of what it used is empty.
     */
    public record TeamMentorPartDTO(
            @NonNull Status status,

            @Schema(description = "Only when COMPOSED") @Nullable
            String body,

            @NonNull List<TeamCitationDTO> citations,
            @Nullable TeamChoicePointDTO choicePoint,
            @NonNull List<TeamRevisitDTO> revisits,
            @NonNull TeamAnswerUseDTO answerUse) {
        public TeamMentorPartDTO {
            citations = List.copyOf(citations);
            revisits = List.copyOf(revisits);
            if (status != Status.COMPOSED
                    && (body != null || !citations.isEmpty() || choicePoint != null || !revisits.isEmpty()))
                throw new IllegalArgumentException("Only a composed message has content");
        }
    }

    @Schema(name = "TeamMentorMessageStatus")
    public enum Status {
        COMPOSED,
        NOT_COMPOSED,
        STALE
    }

    /** A member as the discussion shows them. A member who left the team keeps their name, and {@code former} is true. */
    public record TeamAuthorDTO(
            @Nullable Long accountId,
            @Nullable String displayName,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean you,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean former) {}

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

    /** The one strategy choice that a review leaves the team on one problem. Two or three options. */
    public record TeamChoicePointDTO(
            @NonNull UUID problemId,
            @NonNull List<TeamOptionDTO> options,
            @NonNull List<TeamCitationDTO> citations) {
        public TeamChoicePointDTO {
            options = List.copyOf(options);
            citations = List.copyOf(citations);
        }
    }

    public record TeamOptionDTO(@NonNull String id, @NonNull String text) {}

    /** What a later review says about a decision that the team recorded. The decision itself is read where it lives. */
    public record TeamRevisitDTO(
            @NonNull UUID decisionId,
            @NonNull UUID decisionRecordId,
            @NonNull TeamRevisitConclusion conclusion,
            @NonNull String statement,
            @NonNull List<TeamCitationDTO> citations) {
        public TeamRevisitDTO {
            citations = List.copyOf(citations);
        }
    }

    @Schema(name = "TeamRevisitConclusion")
    public enum TeamRevisitConclusion {
        CHANGE_SHOWN,
        STILL_UNCERTAIN,
        TRADE_OFF,
        FULLY_EVIDENCED
    }

    /** What Hephaestus used for a message, as counts from rows. */
    public record TeamAnswerUseDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) int observations,
            @Schema(requiredMode = RequiredMode.REQUIRED) int decisions,
            @Schema(requiredMode = RequiredMode.REQUIRED) int messages) {
        public static final TeamAnswerUseDTO NONE = new TeamAnswerUseDTO(0, 0, 0);
    }
}
