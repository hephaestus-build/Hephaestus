package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * A sealed review's mentor calls, on the attempt's frozen route as it routes now ({@link MentorReviewRoutes#current}).
 * The gateway applies every rule of a model call ({@link RunModelCalls}).
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class MentorReviewCalls implements ReviewModelCalls {
    private final MentorReviewRoutes routes;
    private final RunModelCalls calls;

    @Override
    public Answer ask(Call call) {
        var route = routes.current(call.scope(), call.review(), call.route()).orElse(null);
        if (route == null) return new Answer.Refused("ROUTE_CHANGED", true);
        return answer(calls.ask(new RunModelCalls.Call(
                call.attemptId(),
                call.leaseEpoch(),
                call.review().reviewId(),
                call.deadline(),
                route,
                prompt(call.prompt()),
                call.prompt().session().name(),
                call.lean())));
    }

    private static RunModelCalls.Prompt prompt(ReviewModelCalls.Prompt prompt) {
        return new RunModelCalls.Prompt(
                prompt.system(), prompt.input(), prompt.toolName(), prompt.toolDescription(), prompt.toolParameters());
    }

    /** The gateway's answer as the mentor reads it. */
    private static ReviewModelCalls.Answer answer(RunModelCalls.Answer answer) {
        return switch (answer) {
            case RunModelCalls.Answer.Called(String arguments, String model) ->
                new ReviewModelCalls.Answer.Called(arguments, model);
            case RunModelCalls.Answer.NoCall() -> new ReviewModelCalls.Answer.NoCall();
            case RunModelCalls.Answer.Cut() -> new ReviewModelCalls.Answer.Cut();
            case RunModelCalls.Answer.Refused(String reason, boolean ended) ->
                new ReviewModelCalls.Answer.Refused(reason, ended);
        };
    }
}
