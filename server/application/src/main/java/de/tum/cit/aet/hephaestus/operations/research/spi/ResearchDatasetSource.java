package de.tum.cit.aet.hephaestus.operations.research.spi;

/**
 * One owner's part of a research export. Instance calls every part inside one repeatable-read transaction, so each
 * part reads the same snapshot and opens no transaction of its own. A part reads only the tables that its module owns,
 * and keeps the audience rules and the redaction of those rows: a row that a part returns is a row that the
 * export may name.
 *
 * <p>Parts run in {@link Phase} order. A part sees the rows that earlier phases returned through {@link ResearchRows}
 * and returns its own through the same object.
 */
public interface ResearchDatasetSource {

    /** The order of the parts: a later phase reads what an earlier phase returned. */
    enum Phase {
        /** The results of the participants and the problems that they cite. */
        RESULTS,
        /** The feedback for the participants, with its basis, decisions and responses. */
        FEEDBACK,
        /** The reviews and review practices that the results and the feedback belong to. */
        REVIEWS,
        /** The items, practices and practice versions that the earlier rows name. */
        CATALOG
    }

    Phase phase();

    /**
     * Reads this owner's rows for the window and adds them to {@code rows}. A part whose rows can grow without bound
     * refuses the window with {@link ResearchWindow#tooMany()} as soon as it holds one row more than its limit, before
     * it materializes the rest.
     */
    void read(ResearchWindow window, ResearchRows rows);
}
