package de.tum.cit.aet.hephaestus.operations.research;

import de.tum.cit.aet.hephaestus.mentoring.contract.MentorFigures.BasisRow;
import de.tum.cit.aet.hephaestus.mentoring.contract.MentorFigures.DecisionRow;
import de.tum.cit.aet.hephaestus.mentoring.contract.MentorFigures.FeedbackRow;
import de.tum.cit.aet.hephaestus.mentoring.contract.MentorFigures.ResponseRow;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults.ProblemRow;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults.ResultRow;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews.ReviewPracticeRow;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews.ReviewRow;
import java.util.List;
import java.util.Map;
import lombok.With;

/**
 * The rows of one export, from Reviews, the Mentor, Practices and Work, with database identifiers. These identifiers never leave
 * the server: the export replaces every one of them with a per-export key. Each owner
 * applies its own redaction before it answers. Some rows and columns are only for the checks of the assembler, such as
 * feedback without its complete support, the slug of a practice that this release does not ship, and a review digest
 * that does not match. The file does not name them.
 *
 * @param bundle the practices and versions of this export and the catalog that this release ships
 */
@With
record ResearchRows(
        List<ResultRow> results,
        List<ProblemRow> problems,
        List<ReviewRow> reviews,
        List<ReviewPracticeRow> reviewPractices,
        List<ItemRow> items,
        List<FeedbackRow> feedback,
        List<BasisRow> basis,
        List<DecisionRow> decisions,
        List<ResponseRow> responses,
        BundleMatch bundle) {

    /** The rows before the first owner answers. */
    static final ResearchRows NONE = new ResearchRows(
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            new BundleMatch(List.of(), List.of(), Map.of()));

    ResearchRows {
        results = List.copyOf(results);
        problems = List.copyOf(problems);
        reviews = List.copyOf(reviews);
        reviewPractices = List.copyOf(reviewPractices);
        items = List.copyOf(items);
        feedback = List.copyOf(feedback);
        basis = List.copyOf(basis);
        decisions = List.copyOf(decisions);
        responses = List.copyOf(responses);
    }

    record ItemRow(long id, String kind) {}
}
