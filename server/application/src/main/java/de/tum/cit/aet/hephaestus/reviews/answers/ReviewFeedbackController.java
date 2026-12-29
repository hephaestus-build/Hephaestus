package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.ReadsContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SandboxRoute
@RestController
@ConditionalOnAgentRuntime
@Profile("!specs & !cds-training")
@RequestMapping("/internal/agent/runs/{runId}/review/feedback")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class ReviewFeedbackController {
    private final ReviewAnswerGate gate;
    private final AfterReview feedback;
    private final ReviewStepQuery journal;
    private final JsonMapper json;

    @GetMapping("/readers")
    @ReadsContext
    public List<AfterReview.Reader> readers(SandboxRun run) {
        return Objects.requireNonNull(gate.checked(
                run, null, identity -> feedback.readers(identity.feedback(), () -> gate.requirePhase(run, true))));
    }

    @PostMapping("/check")
    @ReadsContext
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(
            responseCode = "422",
            description = "The answer needs a correction",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
    public void check(
            SandboxRun run,
            @RequestBody(
                            content =
                                    @Content(
                                            mediaType = "application/json",
                                            schema = @Schema(implementation = AfterReview.Piece.class)))
                    @org.springframework.web.bind.annotation.RequestBody
                    JsonNode request) {
        gate.checked(run, null, identity -> {
            var piece = piece(request);
            feedback.check(identity.feedback(), piece.reader(), piece.answer(), () -> gate.requirePhase(run, true));
            return null;
        });
    }

    @PutMapping
    @ReadsContext
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(
            responseCode = "422",
            description = "The submission needs a correction",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
    public void store(
            SandboxRun run,
            @RequestBody(
                            content =
                                    @Content(
                                            mediaType = "application/json",
                                            schema =
                                                    @Schema(
                                                            oneOf = {
                                                                AfterReview.Pieces.class,
                                                                AfterReview.FailedSubmission.class
                                                            })))
                    @org.springframework.web.bind.annotation.RequestBody(required = false)
                    byte @Nullable [] request) {
        gate.checked(run, null, identity -> {
            feedback.store(
                    identity.feedback(),
                    () -> submission(request),
                    (reader, answer) -> journal.acceptedFeedbackAnswer(identity, reader, answer),
                    reader -> journal.failedFeedbackReason(identity, reader),
                    () -> gate.requirePhase(run, true));
            return null;
        });
    }

    private AfterReview.Submission submission(byte @Nullable [] bytes) {
        if (bytes == null || bytes.length > 1024 * 1024)
            throw new JobDeliveryException("Give a feedback submission of up to 1 MiB.");
        JsonNode request;
        try {
            request = json.readTree(bytes);
        } catch (JacksonException invalid) {
            throw new JobDeliveryException("Give feedback as a JSON object.", invalid);
        }
        if (request == null
                || !request.isObject()
                || request.size() != 1
                || request.has("pieces") == request.has("failure"))
            throw new JobDeliveryException("Give either pieces or failure.");
        if (request.has("failure")) return failure(request.path("failure"));
        var values = request.path("pieces");
        if (!values.isArray() || values.size() > AfterReview.MAX_READERS)
            throw new JobDeliveryException("Give pieces as a list of up to " + AfterReview.MAX_READERS + " answers.");
        var pieces = new ArrayList<AfterReview.Piece>();
        for (var value : values) pieces.add(piece(value));
        return new AfterReview.Pieces(List.copyOf(pieces));
    }

    private static AfterReview.Failure failure(JsonNode value) {
        if (!value.isObject() || !Set.of("reason", "message", "at").containsAll(value.propertyNames()))
            throw new JobDeliveryException("Use reason, message and optional at in failure.");
        var reason = value.path("reason").asString("");
        var message = value.path("message");
        var at = value.path("at");
        try {
            if (!FailureReason.valueOf(reason).reportedByWorkflow())
                throw new JobDeliveryException("Give failure.reason as a workflow failure reason.");
        } catch (IllegalArgumentException invalid) {
            throw new JobDeliveryException("Give failure.reason as a workflow failure reason.", invalid);
        }
        if (!message.isString()
                || message.asString().isBlank()
                || message.asString().length() > 4096)
            throw new JobDeliveryException("Give failure.message as text of up to 4096 characters.");
        if (!at.isMissingNode()
                && !at.isNull()
                && (!at.isString() || at.asString().length() > 256))
            throw new JobDeliveryException("Give failure.at as text of up to 256 characters.");
        return new AfterReview.Failure(reason, message.asString(), at.asString(null));
    }

    private static AfterReview.Piece piece(JsonNode value) {
        if (!value.isObject() || value.size() != 2) throw new JobDeliveryException("Give a reader and its answer.");
        var reader = value.path("reader");
        if (!reader.isString()) throw new JobDeliveryException("Give reader as an entry id.");
        UUID id;
        try {
            id = UUID.fromString(reader.asString());
            if (!id.toString().equals(reader.asString())) throw new IllegalArgumentException();
        } catch (IllegalArgumentException invalid) {
            throw new JobDeliveryException("Give reader as an entry id.", invalid);
        }
        var answer = value.path("answer");
        if (!answer.isObject()) throw new JobDeliveryException("Give answer as an object.");
        return new AfterReview.Piece(id, answer);
    }
}
