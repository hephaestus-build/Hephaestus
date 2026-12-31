package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** What is planned, being said and said on an item. */
public record Picture(long n, String revision, List<Problem> problems, List<Entry> entries, List<Advice> advice) {
    /**
     * The part that a session may show. A personal problem and its entries are for its person only.
     *
     * @param person the person of a Mentor; null for the work session
     */
    Picture seenBy(@Nullable String person) {
        Set<UUID> own = entries.stream()
                .filter(entry -> entry.key().person().equals(person))
                .map(entry -> entry.key().problem())
                .collect(Collectors.toSet());
        Set<UUID> hidden = problems.stream()
                .filter(problem -> problem.personal() && !own.contains(problem.id()))
                .map(Problem::id)
                .collect(Collectors.toSet());
        return new Picture(
                n,
                revision,
                problems.stream()
                        .filter(problem -> !hidden.contains(problem.id()))
                        .toList(),
                entries.stream()
                        .filter(entry -> !hidden.contains(entry.key().problem()))
                        .toList(),
                advice);
    }
}
