package de.tum.cit.aet.hephaestus.workspaces.practices.review;

import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeReviewPolicy;

/** The workspace's default mode and whether a copy may appear on the work under it. */
public record WorkspaceReviewDefaults(FeedbackMode defaultFeedbackMode, boolean workCopyEnabled) {
    /** A workspace that stored no default: Automatic with no copy on the work, so no post surprises anyone. */
    public static final WorkspaceReviewDefaults UNSET = new WorkspaceReviewDefaults(FeedbackMode.AUTOMATIC, false);

    public static WorkspaceReviewDefaults of(PracticeReviewPolicy settings) {
        return settings.defaultFeedbackMode() == null
                ? UNSET
                : new WorkspaceReviewDefaults(
                        FeedbackMode.valueOf(settings.defaultFeedbackMode()), settings.workCopyEnabled());
    }
}
