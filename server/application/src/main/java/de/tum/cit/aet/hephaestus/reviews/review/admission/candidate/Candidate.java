package de.tum.cit.aet.hephaestus.reviews.review.admission.candidate;

import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultExample;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SearchWarrant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/** One outcome and its admitted evidence, before citation verification. */
public sealed interface Candidate
        permits MetCandidate, NotMetCandidate, DoesNotApplyCandidate, CouldNotDetermineCandidate {

    ResultOutcome outcome();

    /** One line. */
    String summary();

    String explanation();

    /** The result's own citations; empty only on {@link NotMetCandidate}, whose problems carry theirs. */
    List<EvidenceCitation> citations();

    ResultCoverage coverage();

    default List<CandidateProblem> problems() {
        return List.of();
    }

    default @Nullable ResultExample example() {
        return null;
    }

    default @Nullable SearchWarrant search() {
        return null;
    }

    default @Nullable InapplicabilityWarrant inapplicability() {
        return null;
    }

    default List<OpenQuestion> openQuestions() {
        return List.of();
    }

    default List<EvidenceCitation> allCitations() {
        var citations = new ArrayList<>(citations());
        problems().forEach(problem -> citations.addAll(problem.citations()));
        var example = example();
        if (example != null) citations.add(example.citation());
        openQuestions().forEach(question -> {
            var citation = question.citation();
            if (citation != null) citations.add(citation);
        });
        return List.copyOf(citations);
    }

    default Candidate withCitations(UnaryOperator<EvidenceCitation> verified) {
        return with(verified, UnaryOperator.identity());
    }

    /**
     * The candidate with {@code words} applied to each text that the session wrote about the work. A quote of the work
     * stays exact, because it is compared with the work. A quote of the practice's criteria, the paths and the coverage
     * stay as they are too.
     */
    default Candidate withWords(UnaryOperator<String> words) {
        return with(UnaryOperator.identity(), words);
    }

    private Candidate with(UnaryOperator<EvidenceCitation> verified, UnaryOperator<String> words) {
        var summary = words.apply(summary());
        var explanation = words.apply(explanation());
        var search = search();
        var warrant = search == null
                ? null
                : new SearchWarrant(
                        search.consulted(),
                        words.apply(search.lookedFor()),
                        words.apply(search.boundary()),
                        search.hits() == null ? null : words.apply(search.hits()));
        var citations = citations().stream().map(verified).toList();
        var example = example();
        var verifiedExample = example == null
                ? null
                : new ResultExample(verified.apply(example.citation()), words.apply(example.note()));
        var questions = openQuestions().stream()
                .map(question -> new OpenQuestion(
                        words.apply(question.openQuestion()),
                        words.apply(question.wouldSettleIt()),
                        question.citation() == null ? null : verified.apply(question.citation())))
                .toList();
        return switch (this) {
            case MetCandidate met ->
                new MetCandidate(summary, explanation, citations, coverage(), verifiedExample, warrant);
            case NotMetCandidate notMet ->
                new NotMetCandidate(
                        summary,
                        explanation,
                        citations,
                        coverage(),
                        problems().stream()
                                .map(problem -> problem.with(verified, words))
                                .toList(),
                        verifiedExample,
                        warrant,
                        questions);
            case DoesNotApplyCandidate doesNotApply -> {
                var ruledOut = doesNotApply.inapplicability();
                yield new DoesNotApplyCandidate(
                        summary,
                        explanation,
                        citations,
                        coverage(),
                        new InapplicabilityWarrant(
                                ruledOut.consulted(),
                                ruledOut.prerequisite(),
                                words.apply(ruledOut.ruledOutBy()),
                                ruledOut.hits() == null ? null : words.apply(ruledOut.hits())));
            }
            case CouldNotDetermineCandidate undetermined ->
                new CouldNotDetermineCandidate(summary, explanation, citations, coverage(), warrant, questions);
        };
    }
}
