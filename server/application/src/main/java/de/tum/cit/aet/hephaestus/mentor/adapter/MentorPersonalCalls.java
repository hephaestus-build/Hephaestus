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
            PersonalAttemptCredential credential, Instant deadline, ReviewModelCalls.Prompt prompt, boolean lean) {
        return MentorReviewCalls.answer(calls.askPersonal(
                new RunModelCalls.PersonalCall(credential, deadline, MentorReviewCalls.prompt(prompt), lean)));
    }
}
