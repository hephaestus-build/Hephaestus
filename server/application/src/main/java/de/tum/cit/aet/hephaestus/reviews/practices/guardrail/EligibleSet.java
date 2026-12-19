package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackPlaces;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The problems that one copy on the work may state: those of one review, account and version whose result is Not met,
 * whose practice's destinations take the work unasked, that every reader of the work may read, and that no confirmed
 * exclusion leaves out. A capture failure produces no Not met result, so it never adds a problem.
 *
 * @param problems the eligible problems, in the server's order
 */
public record EligibleSet(List<ObservedProblem> problems) {
    public EligibleSet {
        problems = List.copyOf(problems);
    }

    public static EligibleSet of(WorkCopyFacts facts) {
        return new EligibleSet(facts.problems().stream()
                .filter(problem -> problem.reviewId().equals(facts.reviewId())
                        && problem.developerId() == facts.developerId()
                        && problem.version().equals(facts.version()))
                .filter(problem -> problem.outcome() == ResultOutcome.NOT_MET)
                .filter(problem -> places(problem.mode()).allowsUnasked(FeedbackDestination.ON_WORK))
                .filter(ObservedProblem::readableOnWork)
                .filter(problem -> !problem.excluded())
                .toList());
    }

    /**
     * The Critical and Major problems, which the copy states first. Severity orders them, then the server's order, so
     * two people with the same observations get the same list.
     */
    public List<ObservedProblem> required() {
        return problems.stream()
                .filter(EligibleSet::required)
                .sorted(Comparator.comparingInt(problem -> problem.severity().rank()))
                .toList();
    }

    public Optional<ObservedProblem> find(UUID problemId) {
        return problems.stream()
                .filter(problem -> problem.problemId().equals(problemId))
                .findFirst();
    }

    public boolean isEmpty() {
        return problems.isEmpty();
    }

    static boolean required(ObservedProblem problem) {
        return problem.severity() == Severity.CRITICAL || problem.severity() == Severity.MAJOR;
    }

    private static FeedbackPlaces places(FeedbackMode mode) {
        return FeedbackPlaces.of(mode); // #4972 slice 2: read the practice's stored destinations here.
    }
}
