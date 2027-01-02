package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import java.util.Set;

/**
 * A tool's words for one kind of activity. A {@link WorkActivityReader} names the person who did it: for a merge the
 * person who merged.
 *
 * @param code the kind that the tool's activity reads send
 * @param on the kinds of work that it happens on
 * @param measure the count that it belongs to; activities with one measure count each item once together
 * @param did what the person who acted did, for example "merged"
 * @param counted what a count of the measure is called. A count has items and not events, so the noun is the item: "pull
 *     requests with comments". A code that happens on two kinds thus has a word for each
 */
public record ActivityWord(String code, Set<ItemKind> on, String measure, String did, Words counted) {
    public ActivityWord {
        on = Set.copyOf(on);
    }

    /** An activity with a count of its own. */
    public ActivityWord(String code, ItemKind on, String did, Words counted) {
        this(code, Set.of(on), code, did, counted);
    }
}
