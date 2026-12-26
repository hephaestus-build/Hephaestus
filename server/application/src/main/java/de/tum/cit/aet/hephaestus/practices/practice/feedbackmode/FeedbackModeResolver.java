package de.tum.cit.aet.hephaestus.practices.practice.feedbackmode;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeSource;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaults;
import org.jspecify.annotations.Nullable;

public final class FeedbackModeResolver {
    private FeedbackModeResolver() {}

    public static EffectiveFeedbackMode resolve(
            @Nullable FeedbackMode practice, @Nullable FeedbackMode group, @Nullable FeedbackMode workspace) {
        if (practice != null) return new EffectiveFeedbackMode(practice, FeedbackModeSource.PRACTICE);
        if (group != null) return new EffectiveFeedbackMode(group, FeedbackModeSource.GROUP);
        if (workspace != null) return new EffectiveFeedbackMode(workspace, FeedbackModeSource.WORKSPACE);
        return new EffectiveFeedbackMode(
                WorkspaceReviewDefaults.UNSET.defaultFeedbackMode(), FeedbackModeSource.INSTANCE);
    }

    /** The mode that the practice sets, or else its group; null when both follow the default of the workspace. */
    public static @Nullable FeedbackMode chosenMode(Practice practice) {
        var resolved = resolvePractice(practice, null);
        return resolved.source() == FeedbackModeSource.INSTANCE ? null : resolved.mode();
    }

    public static EffectiveFeedbackMode resolvePractice(Practice practice, @Nullable FeedbackMode workspace) {
        PracticeGroup group = practice.getGroup();
        return resolve(practice.getFeedbackMode(), group == null ? null : group.getFeedbackMode(), workspace);
    }

    public static EffectiveFeedbackMode resolveGroup(@Nullable PracticeGroup group, @Nullable FeedbackMode workspace) {
        return resolve(null, group == null ? null : group.getFeedbackMode(), workspace);
    }

    /**
     * Whether a copy may appear on the work for {@code practice}. A workspace that stored no default has it off, and so
     * has one whose default turned it off. An override with a mode of its own can only narrow: its {@code false}
     * wins, and its {@code true} cannot turn on what the workspace turned off.
     */
    public static boolean workCopyOn(Practice practice, @Nullable FeedbackMode workspace, boolean workspaceWorkCopy) {
        return allows(practice.getFeedbackMode(), practice.isWorkCopyEnabled())
                && workCopyOnFollowing(practice.getGroup(), workspace, workspaceWorkCopy);
    }

    /** The same answer for a practice that sets no mode of its own and sits in {@code group}, or in none. */
    public static boolean workCopyOnFollowing(
            @Nullable PracticeGroup group, @Nullable FeedbackMode workspace, boolean workspaceWorkCopy) {
        if (workspace == null || !workspaceWorkCopy) return false;
        return group == null || allows(group.getFeedbackMode(), group.isWorkCopyEnabled());
    }

    /** The flag of an override counts only while the override sets a mode. */
    private static boolean allows(@Nullable FeedbackMode mode, boolean workCopyEnabled) {
        return mode == null || workCopyEnabled;
    }

    public static FeedbackMode effectiveModeOf(Practice practice, @Nullable FeedbackMode workspace) {
        return resolvePractice(practice, workspace).mode();
    }
}
