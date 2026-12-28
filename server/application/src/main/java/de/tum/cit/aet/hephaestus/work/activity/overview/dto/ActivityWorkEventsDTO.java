package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Recorded events on one piece of work, in time order. */
public record ActivityWorkEventsDTO(
        List<Event> events, @Nullable Integer nextPage) {
    /** The person the ledger counts this event for, which for a merge or close is the work's author. */
    public record Event(Instant occurredAt, ActivityKind kind, UserInfoDTO person) {}
}
