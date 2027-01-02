package de.tum.cit.aet.hephaestus.reviews.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.springframework.modulith.NamedInterface;

@JsonInclude(JsonInclude.Include.ALWAYS)
@NamedInterface(name = "run-records", propagate = false)
public record OwnItemEventDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String displayName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant occurredAt) {}
