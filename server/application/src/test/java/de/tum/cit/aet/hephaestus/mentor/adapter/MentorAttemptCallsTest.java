package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence.Sent;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.reviews.handler.SealedAdmissions;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MentorAttemptCallsTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;
    private static final long CONNECTION = 11L;
    private static final long MODEL = 12L;
    private static final CallAttempt ATTEMPT = new CallAttempt(
            CallSource.MENTOR, UUID.randomUUID(), 4, null, WORKSPACE, ReviewModelCalls.Session.PRACTICE_PAGE.name());

    private final MentorDispatchFence fence = mock(MentorDispatchFence.class);
    private final MentorAttemptCalls calls = new MentorAttemptCalls(
            mock(MentorCallSources.class),
            fence,
            mock(MentorReviewRoutes.class),
            mock(RunModelRoutes.class),
            mock(TeamAiReviewCheck.class),
            mock(ReviewSnapshotQuery.class),
            mock(RunModelUsage.class),
            mock(SealedAdmissions.class));

    /** The fence checks again what the call's session read, so the call names its session to it. */
    @ParameterizedTest
    @CsvSource({"SENT, SENT", "BUSY, BUSY", "ENDED, ENDED"})
    void shouldSendInsideTheFenceOfItsOwnLeaseModelAndSession(Admission admission, Sent expected) {
        Runnable send = () -> {};
        when(fence.send(
                        ATTEMPT.id(),
                        4L,
                        FrozenRoute.workspace(WORKSPACE, ModelCatalog.INSTANCE, MODEL, CONNECTION),
                        ReviewModelCalls.Session.PRACTICE_PAGE,
                        send))
                .thenReturn(admission);

        assertThat(calls.send(
                        ATTEMPT, new ModelTarget(UsageFundingSource.INSTANCE, CONNECTION, MODEL, WORKSPACE), send))
                .isEqualTo(expected);
        verify(fence)
                .send(
                        ATTEMPT.id(),
                        4L,
                        FrozenRoute.workspace(WORKSPACE, ModelCatalog.INSTANCE, MODEL, CONNECTION),
                        ReviewModelCalls.Session.PRACTICE_PAGE,
                        send);
    }

    @Test
    void shouldSendNothingForACallThatNamesNoSession() {
        var unnamed = new CallAttempt(CallSource.MENTOR, ATTEMPT.id(), 4, null, WORKSPACE);

        assertThat(calls.send(
                        unnamed, new ModelTarget(UsageFundingSource.INSTANCE, CONNECTION, MODEL, WORKSPACE), () -> {}))
                .isEqualTo(Sent.ENDED);
        verifyNoInteractions(fence);
    }

    @Test
    void shouldSendNothingForATargetThatNamesNoModel() {
        assertThat(calls.send(
                        ATTEMPT, new ModelTarget(UsageFundingSource.INSTANCE, CONNECTION, null, WORKSPACE), () -> {}))
                .isEqualTo(Sent.ENDED);
        verifyNoInteractions(fence);
    }
}
