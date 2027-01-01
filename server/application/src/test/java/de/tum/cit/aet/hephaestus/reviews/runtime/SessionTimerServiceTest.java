package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.review.AgreedMoment;
import de.tum.cit.aet.hephaestus.reviews.spi.SessionTimers;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class SessionTimerServiceTest {
    private final SessionMomentRepository rows = mock();
    private final SessionTimerService timers = new SessionTimerService(rows);
    private final UUID instruction = UUID.randomUUID();
    private final Instant due = Instant.EPOCH.plusSeconds(60);
    private final AgreedMoment moment = AgreedMoment.session(1, 2, 3, 4L, instruction, "request", due, "reply");

    @Test
    void checksTheConnectionAndItemBeforeTheObservationCanWin() {
        var id = moment.getId();
        when(rows.lock(1, id)).thenReturn(Optional.of(moment));
        var wakes = new ArrayList<SessionTimers.Wake>();
        timers.observe(1, id, 7, 3, "other-connection", "reply", due, due, wakes::add);
        timers.observe(1, id, 2, 8, "other-item", "reply", due, due, wakes::add);
        assertThat(wakes).isEmpty();
        assertThat(moment.getReachedBy()).isNull();
        timers.observe(1, id, 2, 3, "same-item", "reply", due, due, wakes::add);
        timers.timeout(1, id, due, wakes::add);
        assertThat(wakes).containsExactly(new SessionTimers.Wake(1, 3, 4L, instruction, "same-item"));
        assertThat(moment.isDelivered()).isTrue();
    }

    @Test
    void aRefusedWakeLeavesNoDeliveryReceipt() {
        var id = moment.getId();
        when(rows.lock(1, id)).thenReturn(Optional.of(moment));
        timers.timeout(1, id, due, _ -> false);
        assertThat(moment.getReachedBy()).isEqualTo("timeout");
        assertThat(moment.isDelivered()).isFalse();
    }
}
