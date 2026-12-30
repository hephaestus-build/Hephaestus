package de.tum.cit.aet.hephaestus.connections.connection;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;

@Schema(description = "A connection that an admin started at the provider and nobody finished")
public record StartedSetupDTO(
        @NonNull @Schema(description = "Names this setup to continue or discard it. It gives no access at the provider")
        String id,

        @NonNull @Schema(description = "The tool, as in the list of tools", example = "github")
        String tool,

        @NonNull Instant startedAt,

        @NonNull @Schema(description = "When Hephaestus forgets this setup")
        Instant expiresAt,

        @NonNull @Schema(description = "Whether the caller started it, and not another admin")
        Boolean startedByMe) {}
