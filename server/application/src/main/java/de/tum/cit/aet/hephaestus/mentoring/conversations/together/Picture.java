package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** What is planned, being said and said on an item. */
public record Picture(long n, String revision, List<Problem> problems, List<Entry> entries) {
    /**
     * The part that a session may show. An entry of the private place is for its person only: nobody else learns what was
     * told there, or that something was. A problem that only private entries name is there for their people only.
     *
     * @param person the person of a personal session; null for the shared session
     */
    Picture seenBy(@Nullable String person) {
        List<Entry> shown = entries.stream()
                .filter(entry -> entry.key().place() == Place.WORK
                        || entry.key().person().equals(person))
                .toList();
        Set<UUID> named = shown.stream().map(entry -> entry.key().problem()).collect(Collectors.toSet());
        return new Picture(
                n,
                revision,
                problems.stream()
                        .filter(problem -> named.contains(problem.id()))
                        .toList(),
                shown);
    }

    List<Entry> of(UUID problem) {
        return entries.stream()
                .filter(entry -> entry.key().problem().equals(problem))
                .toList();
    }

    /** Whether nobody may tell this person about the problem on the work. It can be there for somebody else. */
    boolean onlyInPrivate(UUID problem, String person) {
        return of(problem).stream()
                .filter(entry -> entry.key().person().equals(person))
                .allMatch(entry -> entry.key().place() == Place.PRIVATE);
    }
}
