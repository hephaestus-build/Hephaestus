package de.tum.cit.aet.hephaestus.evaluation.traces.dto;

import de.tum.cit.aet.hephaestus.reviews.history.ItemReviews;
import java.util.List;
import java.util.UUID;

/** The question as the Workflow asked it, with the answers recorded by this review. */
public record TraceQuestionDTO(
        UUID reviewId,
        String workflow,
        String workflowVersionId,
        String question,
        int answered,
        int notApplicable,
        int inconclusive,
        List<String> omissions) {
    public static TraceQuestionDTO of(ItemReviews.Question row) {
        return new TraceQuestionDTO(
                row.reviewId(),
                row.workflow(),
                Long.toString(row.version()),
                row.question(),
                row.answered(),
                row.notApplicable(),
                row.inconclusive(),
                row.omissions());
    }
}
