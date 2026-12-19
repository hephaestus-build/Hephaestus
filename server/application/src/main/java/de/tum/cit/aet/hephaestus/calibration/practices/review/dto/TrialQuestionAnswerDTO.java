package de.tum.cit.aet.hephaestus.calibration.practices.review.dto;

import de.tum.cit.aet.hephaestus.reviews.practices.review.admission.QuestionAnswer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * How a trial's practice answered one of its questions, in order. The trial's outcome derives from these answers.
 *
 * @param question the question's text in the tried version
 * @param answer the answer; absent when this answer failed its check and stopped the trial
 * @param summary the fact about the work that decides the answer
 * @param nextStep for no, the change that would make the answer yes; for open, the evidence that would settle it
 * @param corrected whether the answer came after the practice's one correction
 * @param refused the check that stopped the trial at this question
 */
public record TrialQuestionAnswerDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String key,
        @Nullable String question,
        QuestionAnswer.@Nullable Answer answer,
        @Nullable String summary,
        @Nullable String nextStep,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TrialAnswerCitationDTO> citations,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean corrected,
        QuestionAnswer.@Nullable Check refused) {}
