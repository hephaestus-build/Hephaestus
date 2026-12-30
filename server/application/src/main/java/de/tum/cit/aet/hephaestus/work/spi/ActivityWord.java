package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Set;

/**
 * A tool's words for one kind of activity. The two forms can name different people: a merge is counted for the author
 * of the work, and the event names the person who merged it.
 *
 * @param code the kind that the tool's activity reads send
 * @param on the kinds of work that it happens on
 * @param did what the person who acted did, for example "merged"
 * @param counted what a count of it is called for the person that it is credited to, for example "merged pull requests"
 */
public record ActivityWord(String code, Set<ItemKind> on, String did, ItemDescriptor.Words counted) {
    public ActivityWord {
        on = Set.copyOf(on);
    }

    public ActivityWord(String code, ItemKind on, String did, ItemDescriptor.Words counted) {
        this(code, Set.of(on), did, counted);
    }
}
