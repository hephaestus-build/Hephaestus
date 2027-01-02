package de.tum.cit.aet.hephaestus.context.entities.items.spi;

/**
 * One kind of activity that the overview of a tool counts. A count has items and not events.
 *
 * @param code the kind that the tool's {@link WorkActivityReader} sends
 * @param on the kind of work that it happens on. A code that happens on two kinds is declared for each
 * @param measure the count that it belongs to. Activities with one measure count each item once together
 */
public record CountedActivity(String code, ItemKind on, String measure) {
    /** An activity with a count of its own. */
    public CountedActivity(String code, ItemKind on) {
        this(code, on, code);
    }
}
