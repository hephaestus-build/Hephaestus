package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblem;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblemType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What is wrong with a connection, and what an admin does about it")
public record ConnectionProblemDTO(
        @NonNull ConnectionProblemType type,

        @NonNull ConnectionProblemAction action,

        @Schema(description = "When Hephaestus found the problem; absent when it has no record of the time") @Nullable
        Instant since) {
    static @Nullable ConnectionProblemDTO from(@Nullable ConnectionProblem problem) {
        return problem == null ? null : new ConnectionProblemDTO(problem.type(), problem.action(), problem.since());
    }
}
