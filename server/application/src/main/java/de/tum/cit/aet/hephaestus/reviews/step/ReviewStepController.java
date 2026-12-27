package de.tum.cit.aet.hephaestus.reviews.step;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.ReadsContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * Where the program of a review sandbox stores its steps ({@code review-steps.ts}). Both routes accept the same call
 * again. A refusal has its code as its detail. A {@code 422} with a {@link ReviewStepReason} is about the step alone, and
 * each other refusal ends the program.
 */
@SandboxRoute
@RestController
@RequestMapping("/internal/agent/runs/{runId}/steps")
@PreAuthorize("isAuthenticated()")
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@Profile("!specs & !cds-training")
@RequiredArgsConstructor
public class ReviewStepController {
    private static final String SHA_256 = "^[0-9a-f]{64}$";

    private final ReviewSteps steps;

    /** @param loopKey what tells this round of a loop from the others; the path holds only its digest */
    record BeginStep(
            @NotNull @Size(max = ReviewStepLimits.PATH) String path,

            @NotNull ReviewStepKind kind,

            @Schema(nullable = true) @Size(max = ReviewStepLimits.LOOP_KEY) @Nullable
            String loopKey,

            @NotNull @Pattern(regexp = SHA_256) String workflowDigest,

            @NotNull @Pattern(regexp = SHA_256) String inputDigest,

            @NotNull @Size(max = ReviewStepLimits.DEPENDENCIES)
            List<@NotNull @Size(max = ReviewStepLimits.PATH) String> dependsOn) {}

    /** @param output the stored output of a step that is done */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record BegunStep(
            UUID stepId,
            boolean done,
            int tryNumber,
            @Schema(types = {}) @Nullable JsonNode output) {}

    enum End {
        SUCCEEDED,
        FAILED
    }

    record FinishStep(
            @NotNull End status,

            @Schema(
                    types = {},
                    description = "Any JSON value, also null. Required when the step succeeded")
            @Nullable
            JsonNode output,

            @Schema(description = "Required when the step failed") @Nullable
            ReviewStepReason reason,

            @Schema(nullable = true) @Nullable String error) {}

    @PostMapping("/begin")
    @ApiResponse(
            responseCode = "200",
            description = "The try that the program now runs, or the stored output of the step",
            useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "409",
            description =
                    "The claim no longer holds the run, or the review may not go on. Or the path has a success or an"
                            + " open try with another input (STEP_CHANGED), a step that this one rests on has no success"
                            + " (STEP_DEPENDENCY), or the stored output is gone (STEP_EXPIRED). The program ends",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
    @ApiResponse(
            responseCode = "422",
            description = "The review stored too many steps, or the path had too many tries (STEP_LIMIT), or no run"
                    + " of the review can have this step (STEP_REFUSED). The program ends",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
    @ReadsContext
    BegunStep begin(SandboxRun run, @Valid @RequestBody BeginStep step) {
        requireReview(run);
        var path = ReviewStepPath.parse(step.path())
                .filter(parsed -> parsed.isRoundOf(step.loopKey()))
                .orElseThrow(ReviewStepController::refused);
        if (step.loopKey() != null && !ReviewStepContent.isStorable(step.loopKey())) throw refused();
        if (step.dependsOn().stream()
                .anyMatch(each -> ReviewStepPath.parse(each).isEmpty())) throw refused();
        var begun = steps.begin(
                run.fence(),
                new ReviewSteps.Begin(
                        path,
                        step.kind(),
                        step.workflowDigest(),
                        step.inputDigest(),
                        step.dependsOn(),
                        step.loopKey()));
        return new BegunStep(begun.stepId(), begun.output() != null, begun.tryNumber(), begun.output());
    }

    @PostMapping("/{stepId}/finish")
    @ApiResponse(responseCode = "204", description = "The end is stored")
    @ApiResponse(
            responseCode = "409",
            description =
                    "The claim no longer holds the run, or the review may not go on. Or the step is no open try of"
                            + " this claim (STEP_REFUSED). The program ends",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
    @ApiResponse(
            responseCode = "422",
            description =
                    "The server cannot store the output (LIMIT or INVALID_OUTPUT). The program then ends"
                            + " the step as failed and can go on. With STEP_REFUSED, the end has a wrong form, and the program ends",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ReadsContext
    void finish(SandboxRun run, @PathVariable UUID stepId, @Valid @RequestBody FinishStep end) {
        requireReview(run);
        boolean succeeded = end.status() == End.SUCCEEDED;
        if (succeeded ? end.output() == null || end.reason() != null : end.output() != null || end.reason() == null)
            throw refused();
        if (succeeded) steps.succeed(run.fence(), stepId, Objects.requireNonNull(end.output()));
        else steps.fail(run.fence(), stepId, Objects.requireNonNull(end.reason()), end.error());
    }

    private static void requireReview(SandboxRun run) {
        if (run.kind() != AgentRunKind.REVIEW) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static ResponseStatusException refused() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, ReviewSteps.Stop.STEP_REFUSED.name());
    }
}
