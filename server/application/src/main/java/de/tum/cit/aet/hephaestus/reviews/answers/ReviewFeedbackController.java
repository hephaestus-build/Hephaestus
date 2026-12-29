package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.ReadsContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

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

    @GetMapping("/readers")
    @ReadsContext
    public List<AfterReview.Reader> readers(SandboxRun run) {
        return Objects.requireNonNull(
                gate.checked(run, null, identity -> feedback.readers(identity, () -> gate.requireAuthority(run))));
    }

    @PostMapping("/check")
    @ReadsContext
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void check(SandboxRun run, @RequestBody JsonNode request) {
        gate.checked(run, null, identity -> {
            var piece = piece(request);
            feedback.check(identity, piece.reader(), piece.answer(), () -> gate.requireAuthority(run));
            return null;
        });
    }

    @PutMapping
    @ReadsContext
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void store(SandboxRun run, @RequestBody JsonNode request) {
        gate.checked(run, null, identity -> {
            feedback.store(identity, () -> submission(request), () -> gate.requireAuthority(run));
            return null;
        });
    }

    private static AfterReview.Submission submission(JsonNode request) {
        if (!request.isObject() || request.has("pieces") == request.has("failure"))
            throw new JobDeliveryException("Give either pieces or failure.");
        if (request.has("failure")) return failure(request.path("failure"));
        var values = request.path("pieces");
        if (!values.isArray()) throw new JobDeliveryException("Give pieces as a list.");
        var pieces = new ArrayList<AfterReview.Piece>();
        for (var value : values) pieces.add(piece(value));
        return new AfterReview.Pieces(List.copyOf(pieces));
    }

    private static AfterReview.Failure failure(JsonNode value) {
        var reason = value.path("reason").asString("");
        var message = value.path("message");
        var at = value.path("at");
        ReviewStepView.FailureReason known;
        try {
            known = ReviewStepView.FailureReason.valueOf(reason);
        } catch (IllegalArgumentException invalid) {
            throw new JobDeliveryException("Give failure.reason as a workflow failure reason.");
        }
        if (known == ReviewStepView.FailureReason.PROVIDER_AWAY || known == ReviewStepView.FailureReason.INTERRUPTED)
            throw new JobDeliveryException("Give failure.reason as a workflow failure reason.");
        if (!message.isString()
                || message.asString().isBlank()
                || message.asString().length() > 4096)
            throw new JobDeliveryException("Give failure.message as text of up to 4096 characters.");
        if (!at.isMissingNode() && (!at.isString() || at.asString().length() > 256))
            throw new JobDeliveryException("Give failure.at as text of up to 256 characters.");
        return new AfterReview.Failure(reason, message.asString(), at.asString(null));
    }

    private static AfterReview.Piece piece(JsonNode value) {
        var reader = value.path("reader");
        if (!reader.isString()) throw new JobDeliveryException("Give reader as an entry id.");
        UUID id;
        try {
            id = UUID.fromString(reader.asString());
        } catch (IllegalArgumentException invalid) {
            throw new JobDeliveryException("Give reader as an entry id.");
        }
        var answer = value.path("answer");
        if (!answer.isObject()) throw new JobDeliveryException("Give answer as an object.");
        return new AfterReview.Piece(id, answer);
    }
}
