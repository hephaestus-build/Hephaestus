package de.tum.cit.aet.hephaestus.practices.practice.feedbackmode;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeSource;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class FeedbackModeResolverTest extends BaseUnitTest {
    @Test
    void shouldUseTheNearestExplicitModeWhenResolved() {
        assertThat(FeedbackModeResolver.resolve(FeedbackMode.OFF, FeedbackMode.AUTOMATIC))
                .isEqualTo(new EffectiveFeedbackMode(FeedbackMode.OFF, FeedbackModeSource.PRACTICE));
        assertThat(FeedbackModeResolver.resolve(null, FeedbackMode.AUTOMATIC))
                .isEqualTo(new EffectiveFeedbackMode(FeedbackMode.AUTOMATIC, FeedbackModeSource.WORKSPACE));
        assertThat(FeedbackModeResolver.resolve(null, null))
                .isEqualTo(new EffectiveFeedbackMode(FeedbackMode.AUTOMATIC, FeedbackModeSource.INSTANCE));
    }

    @Test
    void shouldKeepTheWorkCopyOffWhenNoWorkspaceDefaultIsStored() {
        assertThat(FeedbackModeResolver.workCopyOn(practice(null, true), null, true))
                .isFalse();
        // An override that sets a mode cannot turn on what the instance fallback leaves off.
        assertThat(FeedbackModeResolver.workCopyOn(practice(FeedbackMode.AUTOMATIC, true), null, true))
                .isFalse();
    }

    @Test
    void shouldLetOverridesOnlyNarrowTheWorkspaceWorkCopy() {
        var workspace = FeedbackMode.AUTOMATIC;

        assertThat(FeedbackModeResolver.workCopyOn(practice(null, true), workspace, true))
                .isTrue();
        // The workspace turned it off: an override of true cannot widen it.
        assertThat(FeedbackModeResolver.workCopyOn(practice(FeedbackMode.AUTOMATIC, true), workspace, false))
                .isFalse();
        // An override of false wins over a workspace that turned it on, for the practice.
        var practiceOff = practice(FeedbackMode.AUTOMATIC, false);
        assertThat(FeedbackModeResolver.workCopyOn(practiceOff, workspace, true))
                .isFalse();
    }

    @Test
    void shouldIgnoreTheFlagOfAnOverrideThatSetsNoMode() {
        assertThat(FeedbackModeResolver.workCopyOn(practice(null, false), FeedbackMode.AUTOMATIC, true))
                .isTrue();
    }

    @Test
    void shouldTreatAnUndecidedPracticeAsOffEvenWithAnAutomaticWorkspace() {
        var practice = new Practice();
        assertThat(FeedbackModeResolver.chosenMode(practice)).isEqualTo(FeedbackMode.OFF);
        assertThat(FeedbackModeResolver.effectiveModeOf(practice, FeedbackMode.AUTOMATIC))
                .isEqualTo(FeedbackMode.OFF);
        assertThat(FeedbackModeResolver.workCopyOn(practice, FeedbackMode.AUTOMATIC, true))
                .isFalse();
    }

    private static Practice practice(@Nullable FeedbackMode mode, boolean workCopy) {
        var practice = new Practice();
        practice.setFeedbackMode(mode);
        practice.setWorkCopyEnabled(workCopy);
        practice.setSendingDecided(true);
        return practice;
    }
}
