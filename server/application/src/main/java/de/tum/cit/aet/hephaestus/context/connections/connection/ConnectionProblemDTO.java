package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What is wrong with a connection, and what an admin does about it")
public record ConnectionProblemDTO(
        @NonNull ConnectionProblemType type,

        @NonNull ConnectionProblemAction action,

        @Schema(description = "What an admin can do to repair the connection")
        String repair,

        @Schema(description = "When Hephaestus found the problem; absent when it has no record of the time") @Nullable
        Instant since,

        @Schema(
                description =
                        "Names of the projects that have the problem, in order; absent when the whole connection has it. "
                                + "A project that the workspace no longer monitors has no name here, so the list can be empty")
        @Nullable
        List<String> projects) {
    /** @param projects the names of the projects of the problem that the workspace monitors */
    static @Nullable ConnectionProblemDTO from(
            IntegrationKind kind, @Nullable ConnectionProblem problem, List<String> projects, boolean disabled) {
        return problem == null
                ? null
                : new ConnectionProblemDTO(
                        problem.type(),
                        problem.action(),
                        disabled
                                ? "The connection can be repaired after " + kind.displayName()
                                        + " is enabled on this instance."
                                : problem.action().repair(kind, problem.type()),
                        problem.since(),
                        problem.projectIds().isEmpty() ? null : projects);
    }
}
