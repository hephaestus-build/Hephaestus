package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryEntry;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** A team seal read that the assessment boundary rejects: a raw row that its sealed read does not return. */
@NullMarked
public final class HistoryRowsFixture {
    public @Nullable String summary(CheckHistoryEntry entry) {
        return entry.summary();
    }
}
