package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.Freshness;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The source freshness of one read's views, computed only for the views that a caller asks about. A freshness read
 * reads every check's sources, so a page that quotes a few checks must not read the sources of every check in its
 * look-back. A caller that will ask about several views prefetches them, so their sources are read in one batch.
 *
 * <p>It lives for one read on one thread. Its memo is a plain map, so it must never become a shared cache.
 */
public final class SourceFreshness {

    private final Function<Collection<CheckFacts>, Map<UUID, Freshness>> read;
    private final Map<UUID, Freshness> known = new HashMap<>();

    SourceFreshness(Function<Collection<CheckFacts>, Map<UUID, Freshness>> read) {
        this.read = read;
    }

    /** Reads, in one batch for each read that produced them, the freshness of the views that are not yet known. */
    public static void prefetch(Collection<CheckView> views) {
        views.stream()
                .collect(Collectors.groupingBy(
                        CheckView::freshness, Collectors.mapping(CheckView::check, Collectors.toList())))
                .forEach(SourceFreshness::prefetchRows);
    }

    void prefetchRows(List<CheckFacts> rows) {
        var missing = rows.stream()
                .filter(row -> !known.containsKey(row.id()))
                .distinct()
                .toList();
        if (!missing.isEmpty()) known.putAll(read.apply(missing));
    }

    Freshness of(CheckFacts check) {
        if (!known.containsKey(check.id())) known.putAll(read.apply(List.of(check)));
        return Objects.requireNonNull(known.get(check.id()), "A freshness read left out a check it was given");
    }
}
