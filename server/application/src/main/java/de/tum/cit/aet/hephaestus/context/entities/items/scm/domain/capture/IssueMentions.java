package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import java.util.List;
import java.util.Set;

/**
 * The issues that the words of a change name.
 *
 * @param numbers the numbers in the repository of the change, also those that only a commit message names
 * @param occurrences the places in the title, the description and the branch name
 * @param elsewhere the issues of other repositories of the same provider
 * @param commits whether the commit messages were read
 */
public record IssueMentions(
        Set<Integer> numbers, List<Occurrence> occurrences, List<Elsewhere> elsewhere, boolean commits) {
    public IssueMentions {
        occurrences = List.copyOf(occurrences);
        elsewhere = List.copyOf(elsewhere);
    }

    /** The offsets count UTF-16 units of the text of {@code field}. */
    public record Occurrence(String field, int start, int end, int number, boolean local) {}

    public record Elsewhere(String reference, boolean closing) {}
}
