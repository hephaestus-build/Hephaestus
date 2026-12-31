package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/** One run of the runtime that writes the feedback of a board review. */
public record BoardTextRun(UUID reviewId, int attempt) {
    /** An answer that cannot be used gets one more run. */
    public static final int ATTEMPTS = 2;

    /** What the id of each such run starts with. The id of the run of a review is a UUID. */
    public static final String PREFIX = "board-text:";

    public BoardTextRun {
        if (attempt < 1 || attempt > ATTEMPTS) throw new IllegalArgumentException("invalid");
    }

    public static List<BoardTextRun> of(UUID reviewId) {
        return IntStream.rangeClosed(1, ATTEMPTS)
                .mapToObj(attempt -> new BoardTextRun(reviewId, attempt))
                .toList();
    }

    public static BoardTextRun parse(String id) {
        var parts = id.split(":", -1);
        if (parts.length != 3) throw new IllegalArgumentException("invalid");
        var run = new BoardTextRun(UUID.fromString(parts[1]), Integer.parseInt(parts[2]));
        if (!run.id().equals(id)) throw new IllegalArgumentException("invalid");
        return run;
    }

    public String id() {
        return PREFIX + reviewId + ":" + attempt;
    }
}
