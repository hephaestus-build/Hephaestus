package de.tum.cit.aet.hephaestus.reviews.disputes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionAnswersRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionAnswersRepository.Row;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.QuotesInText;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Conclusion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Written;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class CriterionAnswersServiceTest extends BaseUnitTest {
    private static final Instant AT = Instant.parse("2026-06-01T10:00:00Z");

    @Test
    void shouldReadTheFindingsOfEveryWrittenProblemAtOnce() {
        var rows = mock(CriterionAnswersRepository.class);
        var readers = mock(CheckReaders.class);
        var open = mock(QuoteAccess.class);
        when(open.mayOpen(any())).thenReturn(true);
        when(readers.withQuotes(anyLong(), anyLong(), any()))
                .thenAnswer(call ->
                        call.<Function<QuoteAccess, Object>>getArgument(2).apply(open));
        var found = IntStream.range(0, 20)
                .mapToObj(item -> new Row(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        item,
                        AT,
                        true,
                        false,
                        1,
                        "Is it clear?",
                        "No",
                        "NOT_MET",
                        1,
                        "EVENT",
                        AT))
                .toList();
        when(rows.written(anyLong(), anyLong(), any(), any())).thenReturn(found);
        when(rows.conclusions(eq(1L), any()))
                .thenAnswer(call -> call.<Collection<UUID>>getArgument(1).stream()
                        .collect(Collectors.toMap(
                                Function.identity(), check -> List.of(new Conclusion(check, check, "It is not.")))));
        var written = found.stream()
                .map(row -> new Written(UUID.randomUUID(), 1, AT, Set.of(row.check())))
                .toList();

        var quotes = mock(QuotesInText.class);
        when(quotes.ofEach(anyLong(), any(), any()))
                .thenAnswer(call -> call.<Collection<UUID>>getArgument(1).stream()
                        .collect(Collectors.toMap(
                                Function.identity(), _ -> new QuotesInText.Words(true, true, List.of(), List.of()))));
        var courses = new CriterionAnswersService(rows, readers, quotes, mock(DisputeAuthors.class), Clock.systemUTC())
                .courses(1, 2, written);

        assertThat(courses).hasSize(20);
        for (var one : written)
            assertThat(courses)
                    .hasEntrySatisfying(
                            one.id(),
                            course -> assertThat(course.problems())
                                    .singleElement()
                                    .satisfies(problem -> assertThat(problem.findings())
                                            .extracting(Conclusion::finding)
                                            .containsExactlyElementsOf(one.checks())));
        verify(rows, times(1)).conclusions(anyLong(), any());
    }
}
