package de.tum.cit.aet.hephaestus.reviews.result;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.DeveloperPracticeStandings;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** The Mentor's port over a mocked history, for a reader who may open all quoted work. */
public final class PracticeAssessmentsFixture {
    private PracticeAssessmentsFixture() {}

    /** @param quoted the entries whose stored evidence has quotes */
    public static PracticeAssessments assessments(
            ResultHistoryQuery history,
            ReviewAssignmentQuery assignments,
            RegisteredItemLabels labels,
            ResultHistoryEntry... quoted) {
        var readers = mock(ResultReaders.class);
        lenient().when(readers.withQuotes(anyLong(), anyLong(), any())).thenAnswer(call -> {
            Function<QuoteAccess, ?> read = call.getArgument(2);
            return read.apply(mock(QuoteAccess.class));
        });
        var evidence = mock(QuotedEvidence.class);
        lenient()
                .when(evidence.of(anyLong(), anyLong(), anyCollection(), any()))
                .thenAnswer(call -> {
                    var shown = new HashMap<UUID, QuotedEvidence.Shown>();
                    for (var entry : List.of(quoted))
                        shown.put(
                                entry.resultId(),
                                new QuotedEvidence.Shown(Objects.requireNonNull(entry.evidence()), entry.example()));
                    return shown;
                });
        return new PracticeAssessments(
                history, readers, evidence, assignments, labels, mock(DeveloperPracticeStandings.class));
    }
}
