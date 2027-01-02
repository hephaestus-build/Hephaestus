package de.tum.cit.aet.hephaestus.reviews.workflows.spi;

import java.util.List;

/**
 * What someone asks a review to look at again.
 *
 * @param words the question, in the words of the person or the session that asks
 * @param sources the pinned sources that the question is about
 */
public record ReviewQuestion(String words, List<Source> sources) {
    /** One pinned source and the digest of its text. */
    public record Source(String id, String digest) {}

    /** The limit of the runtime's contract. */
    public static final int MAX_LENGTH = 65_536;

    public ReviewQuestion {
        sources = List.copyOf(sources);
        if (words.isBlank() || words.length() > MAX_LENGTH)
            throw new IllegalArgumentException("A question has between 1 and " + MAX_LENGTH + " characters");
    }
}
