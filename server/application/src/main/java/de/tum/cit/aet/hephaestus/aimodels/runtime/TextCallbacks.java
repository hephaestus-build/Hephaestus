package de.tum.cit.aet.hephaestus.aimodels.runtime;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** The owner of the text runs. Each method checks that its run still waits, and refuses with an error if it does not. */
public interface TextCallbacks {
    /** One attempt of the one model call of a run. */
    record Call(String run, String call, int attempt, String inputDigest) {}

    JsonNode reserve(Call call, String role, int maxInput);

    JsonNode dispatch(Call call, String lease);

    /** Records the charge, also for a run that no longer waits. */
    JsonNode settle(Call call, JsonNode body, String digest);

    /**
     * Takes the end of the run. A repeated or late end changes nothing.
     *
     * @param asked the digest of the system and the prompt that the run was started with, joined by a line feed
     * @param answer the text of the model, or {@code null} when the run failed
     * @param reason why the run failed, or {@code null} when it has an answer
     */
    void ended(String run, String asked, @Nullable String answer, @Nullable String reason);
}
