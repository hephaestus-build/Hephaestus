package de.tum.cit.aet.hephaestus.practices.spi;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import org.jspecify.annotations.Nullable;

/** The workspace's default mode and whether a copy may appear on the work under it. */
public record WorkspaceReviewDefaults(FeedbackMode defaultFeedbackMode, boolean workCopyEnabled) {
    /** A workspace that stored no default: Automatic with no copy on the work, so no post surprises anyone. */
    public static final WorkspaceReviewDefaults UNSET = new WorkspaceReviewDefaults(FeedbackMode.AUTOMATIC, false);

    /** What the stored values put in force. The switch for the copy counts only under a stored mode. */
    public static WorkspaceReviewDefaults of(@Nullable String storedMode, boolean workCopyEnabled) {
        return storedMode == null
                ? UNSET
                : new WorkspaceReviewDefaults(FeedbackMode.valueOf(storedMode), workCopyEnabled);
    }
}
