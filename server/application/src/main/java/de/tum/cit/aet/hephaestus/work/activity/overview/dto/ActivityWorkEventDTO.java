package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** The person the ledger counts this event for, which for a merge or close is the work's author. */
@Schema(name = "ActivityWorkEvent")
public record ActivityWorkEventDTO(
        @NonNull UUID id,
        @NonNull Instant occurredAt,
        @NonNull ActivityKind kind,
        @NonNull UserInfoDTO person) {}
