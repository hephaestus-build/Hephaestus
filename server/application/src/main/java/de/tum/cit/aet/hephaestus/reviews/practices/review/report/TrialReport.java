package de.tum.cit.aet.hephaestus.reviews.practices.review.report;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.practices.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultCandidate;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What a trial keeps in its review's report: each candidate that admission accepted, in place of a result (ADR 0118
 * decision 8). A withheld or refused practice keeps its reason on its membership, as in any review. Version 2 adds the
 * answers of a practice that asks questions; a version 1 report has none.
 */
@NamedInterface(name = "review", propagate = false)
public record TrialReport(
        int schemaVersion,
        List<ResultCandidate> candidates,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<Answers> questions) {
    public static final int VERSION = 2;

    /** The answers of one practice on one item, in the order of its questions. */
    public record Answers(long practiceId, long itemId, List<QuestionAnswer> answers) {
        public Answers {
            answers = List.copyOf(answers);
        }
    }

    public TrialReport {
        candidates = List.copyOf(candidates);
        questions = questions == null ? null : List.copyOf(questions);
    }

    public static TrialReport empty() {
        return new TrialReport(VERSION, List.of(), null);
    }

    public TrialReport with(ResultCandidate candidate) {
        var all = new ArrayList<>(candidates);
        all.add(candidate);
        return new TrialReport(VERSION, all, questions);
    }

    /** Keeps a practice's answers; a later attempt's answers replace an earlier attempt's. */
    public TrialReport with(Answers kept) {
        var all = new ArrayList<Answers>();
        if (questions != null)
            for (var entry : questions)
                if (entry.practiceId() != kept.practiceId() || entry.itemId() != kept.itemId()) all.add(entry);
        all.add(kept);
        return new TrialReport(VERSION, candidates, all);
    }

    /** The answers of a practice on an item, or none. */
    public List<QuestionAnswer> answersOf(long practiceId, long itemId) {
        if (questions == null) return List.of();
        return questions.stream()
                .filter(entry -> entry.practiceId() == practiceId && entry.itemId() == itemId)
                .findFirst()
                .map(Answers::answers)
                .orElse(List.of());
    }
}
