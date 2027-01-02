package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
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
 * @param about the work, or the contribution of one person
 */
public record CheckCandidate(
        long practiceId,
        long practiceVersionId,
        long itemId,
        String revision,
        About about,
        CheckOutcome outcome,
        String summary,
        String explanation,
        CheckEvidence evidence,
        @Nullable CheckExample example,
        @Nullable WorkflowFacts facts,
        List<ProblemCandidate> problems) {
    public CheckCandidate {
        problems = List.copyOf(problems);
    }

    /** The sources that this candidate and its problems cite, and those that its warrants consulted. */
    public Set<String> sourceKinds() {
        var citations = Stream.of(
                evidence.citations().stream(),
                evidence.openQuestions().stream().map(OpenQuestion::citation).filter(Objects::nonNull),
                Stream.ofNullable(example).map(CheckExample::citation),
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
