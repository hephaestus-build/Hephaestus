package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * A person's own question, on the gateway's in-process call ({@link RunModelCalls#askPersonal}), with the prompt and the
 * answer of a review's call. It exists where {@link RunModelCalls} does, so personal readiness, which reads that port,
 * and this call never disagree.
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class MentorPersonalCalls implements PersonalModelCalls {
    private final RunModelCalls calls;

    @Override
    public ReviewModelCalls.Answer ask(
            PersonalAttemptCredential credential, Instant deadline, ReviewModelCalls.ToolPrompt prompt, boolean lean) {
        return answer(calls.askPersonal(new RunModelCalls.PersonalCall(credential, deadline, prompt(prompt), lean)));
    }

    /** The prompt as the gateway takes it; a review's call sends the same shape. */
    static RunModelCalls.Prompt prompt(ReviewModelCalls.ToolPrompt prompt) {
        return new RunModelCalls.Prompt(
                prompt.system(), prompt.input(), prompt.toolName(), prompt.toolDescription(), prompt.toolParameters());
    }

    /** The gateway's answer as the mentor reads it. */
    static ReviewModelCalls.Answer answer(RunModelCalls.Answer answer) {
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
