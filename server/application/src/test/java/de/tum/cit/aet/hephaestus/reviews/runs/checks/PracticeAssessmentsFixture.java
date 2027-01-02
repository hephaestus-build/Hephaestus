package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.DeveloperPracticeStandings;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** Hephaestus's port over a mocked history, for a reader who may open all work that a test does not close. */
public final class PracticeAssessmentsFixture {
    private PracticeAssessmentsFixture() {}

    /** @param quoted the entries whose stored evidence has quotes */
    public static PracticeAssessments assessments(
            CheckHistoryQuery history,
            ReviewAssignmentQuery assignments,
            RegisteredItemLabels labels,
            CheckHistoryEntry... quoted) {
        return assessments(history, assignments, labels, Set.of(), quoted);
    }

    /** @param closed the items that the reader cannot open */
    public static PracticeAssessments assessments(
            CheckHistoryQuery history,
            ReviewAssignmentQuery assignments,
            RegisteredItemLabels labels,
            Set<Long> closed,
            CheckHistoryEntry... quoted) {
        var readers = mock(CheckReaders.class);
        lenient().when(readers.withQuotes(anyLong(), anyLong(), any())).thenAnswer(call -> {
            Function<QuoteAccess, ?> read = call.getArgument(2);
            return read.apply(new Access(closed));
        });
        var evidence = mock(QuotedEvidence.class);
        lenient()
                .when(evidence.of(anyLong(), anyLong(), anyCollection(), any()))
                .thenAnswer(call -> {
                    var shown = new HashMap<UUID, QuotedEvidence.Shown>();
                    for (var entry : List.of(quoted))
                        shown.put(
                                entry.checkId(),
                                new QuotedEvidence.Shown(Objects.requireNonNull(entry.evidence()), entry.example()));
                    return shown;
                });
        return new PracticeAssessments(
                history, readers, evidence, assignments, labels, mock(DeveloperPracticeStandings.class));
    }

    private record Access(Set<Long> closed) implements QuoteAccess {
        @Override
        public boolean mayOpen(@Nullable Long itemId) {
            return itemId != null && !closed.contains(itemId);
        }

        @Override
        public boolean mayQuote(@Nullable Long itemId, @Nullable Long connectionId) {
            return false;
        }

        @Override
        public Map<Long, String> links(Collection<Long> items) {
            return Map.of();
        }
    }
}
