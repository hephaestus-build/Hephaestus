package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.List;

/** Reads actual provider text and placement without changing a copy or a person's thread state. */
public interface FeedbackCopyReader {
    IntegrationKind kind();

    /** A limit of the provider goes on to the caller, because a send that wrote nothing yet can wait for it. */
    List<CopyReadback> read(FeedbackTarget target, List<CopyReadRequest> copies);

    /**
     * Throws while the provider limits the change of a note. An edit whose write started is never sent again, so the
     * editor asks before that.
     */
    default void checkEditLimit(FeedbackTarget target) {}
}
