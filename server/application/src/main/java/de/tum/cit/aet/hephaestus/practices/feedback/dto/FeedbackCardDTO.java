package de.tum.cit.aet.hephaestus.practices.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The copy on the work of one practice-page feedback, as its person's card reads it. {@code copyState} is an open code:
 * each state carries only the fields that it gives a value.
 */
@Schema(
        oneOf = {
            FeedbackCardDTO.NoCopy.class,
            FeedbackCardDTO.Staged.class,
            FeedbackCardDTO.ApprovalRequired.class,
            FeedbackCardDTO.WriteStarted.class,
            FeedbackCardDTO.Posted.class,
            FeedbackCardDTO.Withdrawn.class,
            FeedbackCardDTO.DeadlinePassed.class,
            FeedbackCardDTO.Withheld.class
        },
        discriminatorProperty = "copyState",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "NONE", schema = FeedbackCardDTO.NoCopy.class),
            @DiscriminatorMapping(value = "STAGED", schema = FeedbackCardDTO.Staged.class),
            @DiscriminatorMapping(value = "APPROVAL_REQUIRED", schema = FeedbackCardDTO.ApprovalRequired.class),
            @DiscriminatorMapping(value = "POSTING", schema = FeedbackCardDTO.WriteStarted.class),
            @DiscriminatorMapping(value = "READBACK_FAILED", schema = FeedbackCardDTO.WriteStarted.class),
            @DiscriminatorMapping(value = "POSTED", schema = FeedbackCardDTO.Posted.class),
            @DiscriminatorMapping(value = "WITHDRAWN", schema = FeedbackCardDTO.Withdrawn.class),
            @DiscriminatorMapping(value = "DEADLINE_PASSED", schema = FeedbackCardDTO.DeadlinePassed.class),
            @DiscriminatorMapping(value = "WITHHELD", schema = FeedbackCardDTO.Withheld.class)
        })
public sealed interface FeedbackCardDTO {
    String copyState();

    ItemRefDTO item();

    /** The review put no copy on the work. */
    @Schema(name = "NoCopyCardDTO")
    record NoCopy(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "NONE")
            String copyState,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ItemRefDTO item)
            implements FeedbackCardDTO {
        public NoCopy(ItemRefDTO item) {
            this("NONE", item);
        }
    }

    /** The copy is ready and posts on its own; {@code deadlineAt} only while its send has a deadline. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "StagedCardDTO")
    record Staged(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "STAGED")
            String copyState,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ItemRefDTO item,

            @Nullable Instant deadlineAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            CopyWordsDTO words,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<CardProblemDTO> problems)
            implements FeedbackCardDTO {
        public Staged(
                ItemRefDTO item, @Nullable Instant deadlineAt, CopyWordsDTO words, List<CardProblemDTO> problems) {
            this("STAGED", item, deadlineAt, words, List.copyOf(problems));
        }
    }

    /**
     * A workspace admin approves this practice's feedback before it is posted. The card states only that fact: what an
     * admin has not yet decided, or decided, stays with the admins ({@code FeedbackState.VISIBLE_TO_DEVELOPER}).
     */
    @Schema(name = "ApprovalRequiredCardDTO")
    record ApprovalRequired(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "APPROVAL_REQUIRED")
            String copyState,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ItemRefDTO item)
            implements FeedbackCardDTO {
        public ApprovalRequired(ItemRefDTO item) {
            this("APPROVAL_REQUIRED", item);
        }
    }

    /** A write started: it is still posting, or its send ended without proof that the copy is on the work. */
    @Schema(name = "WriteStartedCardDTO")
    record WriteStarted(
            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"POSTING", "READBACK_FAILED"})
            String copyState,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ItemRefDTO item,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Instant startedAt)
            implements FeedbackCardDTO {}

    /** The copy is on the work. */
    @Schema(name = "PostedCardDTO")
    record Posted(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "POSTED")
            String copyState,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ItemRefDTO item,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Instant postedAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<OwnFeedbackCopyRefDTO> copies,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<CardProblemDTO> problems)
            implements FeedbackCardDTO {
        public Posted(
                ItemRefDTO item, Instant postedAt, List<OwnFeedbackCopyRefDTO> copies, List<CardProblemDTO> problems) {
            this("POSTED", item, postedAt, List.copyOf(copies), List.copyOf(problems));
        }
    }

    /** The person took the copy off the work, or withdrew it before it posted. */
    @Schema(name = "WithdrawnCardDTO")
    record Withdrawn(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "WITHDRAWN")
            String copyState,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ItemRefDTO item,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            CopyWordsDTO words,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Instant withdrawnAt,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "An open code",
                    allowableValues = "PERSON")
            String withdrawnBy)
            implements FeedbackCardDTO {
        public Withdrawn(ItemRefDTO item, CopyWordsDTO words, Instant withdrawnAt, String withdrawnBy) {
            this("WITHDRAWN", item, words, withdrawnAt, withdrawnBy);
        }
    }

    /** A composed copy whose first write did not start by its deadline; its words are kept. */
    @Schema(name = "DeadlinePassedCardDTO")
    record DeadlinePassed(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "DEADLINE_PASSED")
            String copyState,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ItemRefDTO item,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            CopyWordsDTO words)
            implements FeedbackCardDTO {
        public DeadlinePassed(ItemRefDTO item, CopyWordsDTO words) {
            this("DEADLINE_PASSED", item, words);
        }
    }

    /** The copy was not posted on the work. */
    @Schema(name = "WithheldCardDTO")
    record Withheld(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "WITHHELD")
            String copyState,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ItemRefDTO item,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "An open code: a stop reason that the person can act on, or DELIVERY_FAILED")
            String reason)
            implements FeedbackCardDTO {
        public Withheld(ItemRefDTO item, String reason) {
            this("WITHHELD", item, reason);
        }
    }

    /**
     * The exact words of one copy on the work: its summary and the notes anchored in the work. A copy whose notes say
     * everything has no summary.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CopyWordsDTO(
            @Nullable String summary,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<CopyNoteDTO> notes) {
        public CopyWordsDTO {
            notes = List.copyOf(notes);
        }
    }

    @Schema(
            oneOf = {CopyNoteDTO.LineNote.class, CopyNoteDTO.FileNote.class},
            discriminatorProperty = "kind",
            discriminatorMapping = {
                @DiscriminatorMapping(value = "LINE_NOTE", schema = CopyNoteDTO.LineNote.class),
                @DiscriminatorMapping(value = "FILE_NOTE", schema = CopyNoteDTO.FileNote.class)
            })
    sealed interface CopyNoteDTO {
        String kind();

        /** {@code side} names the side of a diff; a note on the file as it stands has none. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(name = "LineNoteDTO")
        record LineNote(
                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "LINE_NOTE")
                String kind,

                @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
                String path,

                @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
                int startLine,

                @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
                int endLine,

                @Nullable CitationSide side,

                @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
                String body)
                implements CopyNoteDTO {}

        @Schema(name = "FileNoteDTO")
        record FileNote(
                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "FILE_NOTE")
                String kind,

                @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
                String path,

                @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
                String body)
                implements CopyNoteDTO {}
    }

    /** A problem that the copy states. {@code label} is the problem's own summary. */
    record CardProblemDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            UUID problemId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String label) {}
}
