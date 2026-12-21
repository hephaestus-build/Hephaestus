package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalModelAdmission;
import java.time.Instant;

/**
 * The model call of a person's own question, on the route that personal admission froze, billed to the personal purse.
 * Before any byte leaves, the model gateway checks that the credential still holds its lease, waits for capacity in the
 * model's call pool, and holds the call's bound against the budget ({@link PersonalModelAdmission#grant}). A refusal
 * sends nothing and spends nothing. A granted call is sent once. The caller holds no transaction.
 */
public interface PersonalModelCalls {
    /**
     * Asks the model to answer {@code prompt} with its one tool. A question is no review, so its prompt names no
     * session.
     *
     * @param deadline when the call must end: the attempt's lease
     * @param lean the call asks the model for no reasoning, as for {@link ReviewModelCalls.Call#lean}
     */
    ReviewModelCalls.Answer ask(
            PersonalAttemptCredential credential, Instant deadline, ReviewModelCalls.ToolPrompt prompt, boolean lean);
}
