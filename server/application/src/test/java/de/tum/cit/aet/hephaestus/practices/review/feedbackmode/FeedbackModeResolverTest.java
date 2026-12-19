package de.tum.cit.aet.hephaestus.practices.review.feedbackmode;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeGroup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackModeSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class FeedbackModeResolverTest extends BaseUnitTest {
    @Test
    void shouldUseTheNearestExplicitModeWhenResolved() {
        assertThat(FeedbackModeResolver.resolve(FeedbackMode.OFF, FeedbackMode.AUTOMATIC, FeedbackMode.APPROVE_FIRST))
                .isEqualTo(new EffectiveFeedbackMode(FeedbackMode.OFF, FeedbackModeSource.PRACTICE));
        assertThat(FeedbackModeResolver.resolve(null, FeedbackMode.OFF, FeedbackMode.AUTOMATIC))
                .isEqualTo(new EffectiveFeedbackMode(FeedbackMode.OFF, FeedbackModeSource.GROUP));
        assertThat(FeedbackModeResolver.resolve(null, null, FeedbackMode.AUTOMATIC))
                .isEqualTo(new EffectiveFeedbackMode(FeedbackMode.AUTOMATIC, FeedbackModeSource.WORKSPACE));
        assertThat(FeedbackModeResolver.resolve(null, null, null))
                .isEqualTo(new EffectiveFeedbackMode(FeedbackMode.AUTOMATIC, FeedbackModeSource.INSTANCE));
    }

    @Test
    void shouldKeepTheWorkCopyOffWhenNoWorkspaceDefaultIsStored() {
        assertThat(FeedbackModeResolver.workCopyOn(practice(null, true, null, true), null, true))
                .isFalse();
        // An override that sets a mode cannot turn on what the instance fallback leaves off.
        assertThat(FeedbackModeResolver.workCopyOn(practice(FeedbackMode.AUTOMATIC, true, null, true), null, true))
                .isFalse();
    }

    @Test
    void shouldLetOverridesOnlyNarrowTheWorkspaceWorkCopy() {
        var workspace = FeedbackMode.AUTOMATIC;

        assertThat(FeedbackModeResolver.workCopyOn(practice(null, true, null, true), workspace, true))
                .isTrue();
        // The workspace turned it off: an override of true cannot widen it.
        assertThat(FeedbackModeResolver.workCopyOn(
                        practice(FeedbackMode.AUTOMATIC, true, FeedbackMode.AUTOMATIC, true), workspace, false))
                .isFalse();
        // An override of false wins over a workspace that turned it on, for the practice and for its group.
        var practiceOff = practice(FeedbackMode.AUTOMATIC, false, null, true);
        var groupOff = practice(null, true, FeedbackMode.AUTOMATIC, false);
        assertThat(FeedbackModeResolver.workCopyOn(practiceOff, workspace, true))
                .isFalse();
        assertThat(FeedbackModeResolver.workCopyOn(groupOff, workspace, true)).isFalse();
    }

    @Test
    void shouldIgnoreTheFlagOfAnOverrideThatSetsNoMode() {
        assertThat(FeedbackModeResolver.workCopyOn(practice(null, false, null, false), FeedbackMode.AUTOMATIC, true))
                .isTrue();
    }

    private static Practice practice(
            @Nullable FeedbackMode mode, boolean workCopy, @Nullable FeedbackMode groupMode, boolean groupWorkCopy) {
        var group = new PracticeGroup();
        group.setFeedbackMode(groupMode);
        group.setWorkCopyEnabled(groupWorkCopy);
        var practice = new Practice();
        practice.setFeedbackMode(mode);
        practice.setWorkCopyEnabled(workCopy);
        practice.setGroup(group);
        return practice;
    }
}
