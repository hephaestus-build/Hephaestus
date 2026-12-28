package de.tum.cit.aet.hephaestus.practices.practice.feedbackmode;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeSource;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaults;
import org.jspecify.annotations.Nullable;

public final class FeedbackModeResolver {
    private FeedbackModeResolver() {}

    public static EffectiveFeedbackMode resolve(@Nullable FeedbackMode practice, @Nullable FeedbackMode workspace) {
        if (practice != null) return new EffectiveFeedbackMode(practice, FeedbackModeSource.PRACTICE);
        if (workspace != null) return new EffectiveFeedbackMode(workspace, FeedbackModeSource.WORKSPACE);
        return new EffectiveFeedbackMode(
                WorkspaceReviewDefaults.UNSET.defaultFeedbackMode(), FeedbackModeSource.INSTANCE);
    }

    /** An undecided practice is off even when no override is stored. */
    public static @Nullable FeedbackMode chosenMode(Practice practice) {
        return practice.isSendingDecided() ? practice.getFeedbackMode() : FeedbackMode.OFF;
    }

    public static EffectiveFeedbackMode resolvePractice(Practice practice, @Nullable FeedbackMode workspace) {
        return resolve(chosenMode(practice), workspace);
    }

    public static boolean workCopyOn(Practice practice, @Nullable FeedbackMode workspace, boolean workspaceWorkCopy) {
        return practice.isSendingDecided()
                && workspace != null
                && workspaceWorkCopy
                && (practice.getFeedbackMode() == null || practice.isWorkCopyEnabled());
    }

    public static FeedbackMode effectiveModeOf(Practice practice, @Nullable FeedbackMode workspace) {
        return resolvePractice(practice, workspace).mode();
    }
}
