package de.tum.cit.aet.hephaestus.reviews.practices.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * How much feedback a partial capture costs: each result that admission withheld because the capture left out part of
 * a source that the result speaks for. Call this after the commit.
 */
@Component
@RequiredArgsConstructor
public class SourceGapMeters {

    private final MeterRegistry registry;

    /**
     * Counts the withheld result once for each code, and once as {@code none} when the capture names no code.
     *
     * @param item the kind of the reviewed item
     * @param source the source whose capture left part of it out
     * @param declared whether the practice declares the source
     */
    public void withheld(String item, String source, List<String> codes, boolean declared) {
        if (codes.isEmpty()) count(item, source, PracticeMetrics.constantLabel(null), declared);
        else
            codes.stream()
                    .map(PracticeMetrics::constantLabel)
                    .distinct()
                    .forEach(gap -> count(item, source, gap, declared));
    }

    private void count(String item, String source, String gap, boolean declared) {
        registry.counter(
                        PracticeMetrics.RESULT_SOURCE_GAPS,
                        "item",
                        item,
                        "source",
                        source,
                        "gap",
                        gap,
                        "declared",
                        Boolean.toString(declared))
                .increment();
    }
}
