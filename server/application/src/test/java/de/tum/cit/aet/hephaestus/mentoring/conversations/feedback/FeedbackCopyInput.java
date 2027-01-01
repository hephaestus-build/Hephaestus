package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record FeedbackCopyInput(
        UUID id,
        FeedbackCopyKind kind,
        int position,
        @Nullable String body,
        @Nullable String path,
        @Nullable Integer startLine,
        @Nullable Integer endLine,
        @Nullable Side side,
        String writeKey) {
    /** Which version of the file counts the lines. */
    public enum Side {
        OLD,
        NEW
    }
}
