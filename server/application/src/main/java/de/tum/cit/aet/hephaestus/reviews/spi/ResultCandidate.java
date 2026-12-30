package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * What a workflow concluded for one target, before the server admits it.
 *
 * @param revision the revision of the item that the workflow judged
 * @param about the work, or the contribution of one tool account
 */
public record ResultCandidate(
        long practiceId,
        long practiceVersionId,
        long itemId,
        String revision,
        About about,
        ResultOutcome outcome,
        String summary,
        String explanation,
        ResultEvidence evidence,
        @Nullable ResultExample example,
        @Nullable WorkflowFacts facts,
        List<ProblemCandidate> problems) {
    public ResultCandidate {
        problems = List.copyOf(problems);
    }

    /** The sources that this candidate and its problems cite, and those that its warrants consulted. */
    public Set<String> sourceKinds() {
        var citations = Stream.of(
                evidence.citations().stream(),
                evidence.openQuestions().stream().map(OpenQuestion::citation).filter(Objects::nonNull),
                Stream.ofNullable(example).map(ResultExample::citation),
                problems.stream().flatMap(problem -> problem.citations().stream()));
        var consulted = Stream.of(
                Stream.ofNullable(evidence.search()).flatMap(search -> search.consulted().stream()),
                Stream.ofNullable(evidence.inapplicability()).flatMap(warrant -> warrant.consulted().stream()));
        return Stream.concat(
                        citations.flatMap(Function.identity()).map(EvidenceCitation::sourceKind),
                        consulted.flatMap(Function.identity()))
                .map(SourceKind::value)
                .collect(Collectors.toUnmodifiableSet());
    }
}
