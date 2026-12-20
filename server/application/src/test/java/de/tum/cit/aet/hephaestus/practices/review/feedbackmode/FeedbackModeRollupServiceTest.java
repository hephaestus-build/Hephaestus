package de.tum.cit.aet.hephaestus.practices.review.feedbackmode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeGroup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.WorkspaceReviewDefaults;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class FeedbackModeRollupServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;

    private final PracticeRepository practices = mock(PracticeRepository.class);
    private final WorkspaceReviewDefaultsProvider defaults = mock(WorkspaceReviewDefaultsProvider.class);
    private final FeedbackModeRollupService service = new FeedbackModeRollupService(practices, defaults);

    @Test
    void shouldCountEachAutomaticPracticeOnceWhereverItsModeAndSwitchComeFrom() {
        workspace(FeedbackMode.AUTOMATIC, true);
        when(practices.findByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(
                        // Automatic from the practice, with its switch on and off.
                        practice(FeedbackMode.AUTOMATIC, true, null, true),
                        practice(FeedbackMode.AUTOMATIC, false, null, true),
                        // Automatic from the group, with its switch on and off.
                        practice(null, true, FeedbackMode.AUTOMATIC, true),
                        practice(null, true, FeedbackMode.AUTOMATIC, false),
                        // Automatic from the workspace. The flags of levels with no mode are ignored.
                        practice(null, false, null, false),
                        // Not Automatic: counted in its own mode only.
                        practice(FeedbackMode.OFF, false, null, true)));

        var rollup = service.rollup(WORKSPACE);

        assertThat(rollup.automatic()).isEqualTo(3);
        assertThat(rollup.automaticWorkCopyOff()).isEqualTo(2);
        assertThat(rollup.off()).isEqualTo(1);
        assertThat(rollup.onRequest()).isZero();
        assertThat(rollup.defaultModeChosen()).isTrue();
        assertThat(rollup.defaultWorkCopyEnabled()).isTrue();
    }

    @Test
    void shouldCountAStoredApproveFirstPracticeAsAutomaticBecauseTheModeHasEnded() {
        workspace(FeedbackMode.AUTOMATIC, true);
        when(practices.findByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(practice(FeedbackMode.APPROVE_FIRST, true, null, true)));

        var rollup = service.rollup(WORKSPACE);

        assertThat(rollup.automatic()).isEqualTo(1);
        assertThat(rollup.off()).isZero();
        assertThat(rollup.onRequest()).isZero();
    }

    @Test
    void shouldCountEveryAutomaticPracticeAsOffWhenTheWorkspaceTurnedTheCopyOff() {
        workspace(FeedbackMode.AUTOMATIC, false);
        when(practices.findByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(
                        practice(FeedbackMode.AUTOMATIC, true, null, true),
                        practice(null, true, FeedbackMode.AUTOMATIC, true),
                        practice(null, true, null, true)));

        var rollup = service.rollup(WORKSPACE);

        assertThat(rollup.automatic()).isZero();
        assertThat(rollup.automaticWorkCopyOff()).isEqualTo(3);
    }

    @Test
    void shouldCountEveryAutomaticPracticeAsOffWhenTheWorkspaceStoredNoMode() {
        when(defaults.rawDefaultFeedbackMode(WORKSPACE)).thenReturn(null);
        when(defaults.forWorkspace(WORKSPACE)).thenReturn(WorkspaceReviewDefaults.UNSET);
        when(practices.findByWorkspaceId(WORKSPACE))
                .thenReturn(
                        List.of(practice(FeedbackMode.AUTOMATIC, true, null, true), practice(null, true, null, true)));

        var rollup = service.rollup(WORKSPACE);

        assertThat(rollup.automatic()).isZero();
        assertThat(rollup.automaticWorkCopyOff()).isEqualTo(2);
        assertThat(rollup.defaultModeChosen()).isFalse();
        assertThat(rollup.defaultWorkCopyEnabled()).isFalse();
    }

    private void workspace(FeedbackMode mode, boolean workCopy) {
        when(defaults.rawDefaultFeedbackMode(WORKSPACE)).thenReturn(mode);
        when(defaults.forWorkspace(WORKSPACE)).thenReturn(new WorkspaceReviewDefaults(mode, workCopy));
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
