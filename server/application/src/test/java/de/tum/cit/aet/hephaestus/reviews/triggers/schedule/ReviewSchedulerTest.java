package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@DisplayName("Review sweep scheduler")
class ReviewSchedulerTest extends BaseUnitTest {

    private static final UUID FIRST = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID SECOND = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002");

    @Mock
    private Workspaces workspaces;

    @Mock
    private ReviewScheduleRepository scheduleRepository;

    @Mock
    private ReviewScheduleBatchOpener opener;

    private ReviewScheduler scheduler() {
        when(workspaces.allIds()).thenReturn(List.of(1L, 2L));
        return new ReviewScheduler(workspaces, scheduleRepository, opener, Clock.systemUTC());
    }

    /** Without a runtime no review could run, so no schedule opens one. */
    @Test
    void shouldRunWithTheRuntimeAndWithoutTheOldAgentSetting() {
        var server = new ApplicationContextRunner()
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(Workspaces.class, () -> mock(Workspaces.class))
                .withBean(ReviewScheduleRepository.class, () -> mock(ReviewScheduleRepository.class))
                .withBean(ReviewScheduleBatchOpener.class, () -> mock(ReviewScheduleBatchOpener.class))
                .withUserConfiguration(ReviewScheduler.class);

        server.withPropertyValues("hephaestus.runtime.url=http://runtime.test")
                .run(context -> assertThat(context).hasSingleBean(ReviewScheduler.class));
        server.run(context -> assertThat(context).doesNotHaveBean(ReviewScheduler.class));
    }

    @Test
    void oneWorkspacesFailedSweepDoesNotStopTheNext() {
        due(1, schedule(FIRST));
        due(2, schedule(SECOND));
        when(opener.openDueRun(eq(FIRST), any())).thenThrow(new IllegalStateException("scope query blew up"));
        when(opener.openDueRun(eq(SECOND), any())).thenAnswer(call -> {
            assertThat(OrganizationJobs.currentWorkspace()).contains(2L);
            return ReviewScheduleOutcome.OPENED;
        });

        scheduler().tick();

        verify(opener).openDueRun(eq(SECOND), any());
    }

    @Test
    void aSweepThatThrewIsPushedToItsNextOccurrenceInsteadOfRetryingEveryFiveMinutes() {
        due(1, schedule(FIRST));
        when(opener.openDueRun(eq(FIRST), any())).thenThrow(new IllegalStateException("scope query blew up"));

        scheduler().tick();

        verify(opener).deferAfterFailure(eq(FIRST), any(Instant.class));
    }

    @Test
    void aFailedDeferralIsSwallowedSoTheRemainingSchedulesStillRun() {
        due(1, schedule(FIRST));
        due(2, schedule(SECOND));
        when(opener.openDueRun(eq(FIRST), any())).thenThrow(new IllegalStateException("scope query blew up"));
        doThrow(new IllegalStateException("and so did the deferral"))
                .when(opener)
                .deferAfterFailure(eq(FIRST), any());
        when(opener.openDueRun(eq(SECOND), any())).thenReturn(ReviewScheduleOutcome.OPENED);

        scheduler().tick();

        verify(opener).openDueRun(eq(SECOND), any());
    }

    @Test
    void aBacklogOfDueSchedulesIsReadPageAfterPageInOneTick() {
        var firstPage = IntStream.range(0, 20)
                .mapToObj(i -> schedule(UUID.randomUUID()))
                .toList();
        var secondPage = IntStream.range(0, 20)
                .mapToObj(i -> schedule(UUID.randomUUID()))
                .toList();
        when(scheduleRepository.findDue(eq(1L), any(), any()))
                .thenReturn(firstPage)
                .thenReturn(secondPage)
                .thenReturn(List.of());
        when(opener.openDueRun(any(), any())).thenReturn(ReviewScheduleOutcome.OPENED);

        scheduler().tick();

        verify(opener, times(40)).openDueRun(any(), any());
    }

    @Test
    void aScheduleThatStaysDueIsTriedOnceInATick() {
        due(1, schedule(FIRST));
        when(opener.openDueRun(eq(FIRST), any())).thenThrow(new IllegalStateException("scope query blew up"));
        doThrow(new IllegalStateException("and so did the deferral"))
                .when(opener)
                .deferAfterFailure(eq(FIRST), any());

        scheduler().tick();

        verify(opener, times(1)).openDueRun(eq(FIRST), any());
    }

    @Test
    void shouldOpenTheSchedulesOfTheNextWorkspaceWhenOneReadFails() {
        when(scheduleRepository.findDue(eq(1L), any(), any())).thenThrow(new IllegalStateException("no answer"));
        due(2, schedule(SECOND));

        scheduler().tick();

        verify(opener).openDueRun(eq(SECOND), any());
    }

    /** The moment of a schedule has a row policy for its workspace, so a read outside of it fails. */
    private void due(long workspace, ReviewSchedule schedule) {
        when(scheduleRepository.findDue(eq(workspace), any(), any())).thenAnswer(read -> {
            assertThat(OrganizationJobs.currentWorkspace()).contains(workspace);
            return List.of(schedule);
        });
    }

    private static ReviewSchedule schedule(UUID id) {
        ReviewSchedule schedule = new ReviewSchedule();
        schedule.setId(id);
        schedule.setWorkspaceId(id.equals(FIRST) ? 1L : 2L);
        return schedule;
    }
}
