package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultHistoryEntry;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** A team seal read that the assessment boundary rejects: a raw row that its sealed read does not return. */
@NullMarked
public final class HistoryRowsFixture {
    public @Nullable String summary(ResultHistoryEntry entry) {
        return entry.summary();
    }
}
