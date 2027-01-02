package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The problems of a plan with their places and names, which are read from the Findings each time. A problem whose Finding
 * is erased, or is being erased, has none. The caller has bound the workspace.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PlannedProblems {
    private final FeedbackDeliveryProblemRepository rows;
    private final FindingWords words;

    /** The problems that a step on the plan holds. */
    List<Problem> of(long workspaceId, Collection<FeedbackDeliveryProblem> held) {
        return withWords(
                workspaceId,
                held,
                FeedbackDeliveryProblem::getFindingVersionId,
                (row, found) -> new Problem(
                        row.problemId(),
                        row.getState(),
                        row.getVersion(),
                        row.getRevision(),
                        row.isSerious(),
                        row.isStrength(),
                        found.where(),
                        found.names()));
    }

    /** Without a lock. */
    List<Problem> read(long workspaceId, long itemId) {
        return withWords(
                workspaceId,
                rows.values(workspaceId, itemId),
                FeedbackDeliveryProblemRepository.Values::getFindingVersionId,
                (row, found) -> new Problem(
                        row.getId(),
                        row.getState(),
                        row.getVersion(),
                        row.getRevision(),
                        FeedbackDeliveryProblem.serious(row.getSeverity()),
                        row.getSeverity() == null,
                        found.where(),
                        found.names()));
    }

    private <T> List<Problem> withWords(
            long workspaceId,
            Collection<T> planned,
            Function<T, UUID> version,
            BiFunction<T, AboutText.Found, Problem> problem) {
        var said = words.of(workspaceId, planned.stream().map(version).toList());
        return planned.stream()
                .map(row -> problem.apply(row, found(said.get(version.apply(row)))))
                .toList();
    }

    private static AboutText.Found found(FindingWords.@Nullable Words text) {
        return text == null
                ? new AboutText.Found(List.of(), List.of())
                : AboutText.placeOf(text.statement(), places(text));
    }

    /** In a description or a comment the lines count inside that text, so only a file gives a place. */
    private static List<Where> places(FindingWords.Words text) {
        return text.places().stream()
                .filter(place -> !place.removed()
                        && place.partKey() != null
                        && (PartType.CHANGED_FILE.wire().equals(place.partType())
                                || PartType.FILE.wire().equals(place.partType())))
                .map(place -> new Where(Objects.requireNonNull(place.partKey()), place.from(), place.to()))
                .distinct()
                .toList();
    }
}
