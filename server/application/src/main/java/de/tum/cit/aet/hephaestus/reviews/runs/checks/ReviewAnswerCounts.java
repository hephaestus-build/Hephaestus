package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Count each question once per piece of work, and each open Finding once, on work the reader can open. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewAnswerCounts {
    private final CheckSummaryRepository checks;
    private final QuestionRepository questions;
    private final CheckReaders readers;
    private final Clock clock;

    public record Counts(long checks, long findings) {}

    record OnItem(long item, long count) {}

    public Counts of(long workspace, long reader) {
        var since = clock.instant().minus(Duration.ofDays(ReviewQuestionsController.DEFAULT_DAYS));
        return readers.withQuotes(
                workspace,
                reader,
                access -> new Counts(
                        visible(checks.byItem(workspace, since), access::mayOpen),
                        visible(questions.openByItem(workspace, since), access::mayOpen)));
    }

    private static long visible(List<OnItem> counts, Predicate<Long> open) {
        return counts.stream()
                .filter(row -> open.test(row.item()))
                .mapToLong(OnItem::count)
                .sum();
    }
}
