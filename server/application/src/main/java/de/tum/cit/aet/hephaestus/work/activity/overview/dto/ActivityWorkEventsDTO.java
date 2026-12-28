package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Recorded events on one piece of work, in time order. */
public record ActivityWorkEventsDTO(
        @NonNull List<Event> events, @Nullable Integer nextPage) {
    /** The person the ledger counts this event for, which for a merge or close is the work's author. */
    @Schema(name = "ActivityWorkEvent")
    public record Event(
            @NonNull UUID id,
            @NonNull Instant occurredAt,
            @NonNull ActivityKind kind,
            @NonNull UserInfoDTO person) {}
}
