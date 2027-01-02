package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class QuietClockTest {
    @Test
    void shouldEndTheOtherQuietTimesWhenOneWorkspaceAndOnePersonFail() {
        var now = Instant.EPOCH;
        var plans = mock(ItemPlans.class);
        var broken = new ItemPlans.Over(2, 7, now, "quiet-7");
        var next = new ItemPlans.Over(2, 8, now, "quiet-8");
        when(plans.workspacesWithQuietOver(now)).thenReturn(List.of(1L, 2L));
        when(plans.quietTimesOver(1, now)).thenThrow(new IllegalStateException("workspace"));
        when(plans.quietTimesOver(2, now)).thenReturn(List.of(broken, next));
        when(plans.endQuietTime(broken, now)).thenThrow(new IllegalStateException("person"));
        when(plans.endQuietTime(next, now)).thenReturn(true);

        assertThat(new QuietClock(plans, Clock.systemUTC()).end(now)).isEqualTo(1);
    }
}
