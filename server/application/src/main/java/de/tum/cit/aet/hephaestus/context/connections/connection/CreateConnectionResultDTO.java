package de.tum.cit.aet.hephaestus.context.connections.connection;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/**
 * The connection, or the step that comes before it. A redirect names no connection, because the provider's answer
 * decides which one it is: a workspace that returns with another team or installation gets a new connection.
 *
 * <p>201 and 200 share this type, although a 201 always has the connection. With a type for each status, the client
 * generator converts no date of the operation, and a client then holds text that is typed as a date.
 */
@Schema(
        description = "The active connection, or what an admin must do first. Exactly one of the two is present.",
        minProperties = 1,
        maxProperties = 1)
public record CreateConnectionResultDTO(
        @Schema(description = "The active connection") @Nullable
        ConnectionSummaryDTO connection,

        @Schema(description = "What an admin must do first. The answer names no connection until then.") @Nullable
        ConnectionNextActionDTO nextAction) {}
