package de.tum.cit.aet.hephaestus.ai.models.config;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The range a workspace administrator may set a binding's per-run timeout to, and the smallest model Hephaestus works with.
 * The timeout ceiling bounds how long any single agent run may last, so anything that must outlive a run derives its
 * window from it.
 */
@NamedInterface(name = "catalog", propagate = false)
public final class ModelAssignmentLimits {

    public static final int MIN_TIMEOUT_SECONDS = 30;

    /** A saved timeout can be shorter than a run needs to start and stop; a run gets at least this. */
    public static final int MIN_RUN_SECONDS = 61;

    public static final int MAX_TIMEOUT_SECONDS = 10800;

    /**
     * The longest one conversation turn runs, whatever its binding says: the hard ceiling of a turn that keeps making
     * progress. A turn that stops making progress ends earlier, when the server's LLM proxy finds its model call silent.
     *
     * <p>A reasoning model writes about 35 tokens a second, and an answer takes a few calls, tools and a context load:
     * 900 seconds hold about 5 calls of 150 seconds. A server runs few turns at once, so the ceiling stays far below a
     * review's.
     */
    public static final int MAX_CONVERSATION_TURN_SECONDS = 900;

    /**
     * The longest one conversation model call runs, a minute past its turn's ceiling. The dispatcher checks the deadline
     * every few seconds, stops the turn and cancels the call; it gives the host 30 seconds to end the turn. A bound at
     * the ceiling could cut the call first, as a plain timeout that Pi retries, instead of a deadline. A personal call's
     * open row is settled at its bound after it.
     */
    public static final Duration CONVERSATION_CALL_CEILING =
            Duration.ofSeconds(MAX_CONVERSATION_TURN_SECONDS).plusMinutes(1);

    /**
     * The smallest context window Hephaestus works in. Its fixed prompt (instructions, tools and the situation) takes about
     * 9,000 tokens. At 10,000 to 12,000 tokens, every turn overflowed and nothing could be compacted.
     */
    public static final int MIN_CONVERSATION_CONTEXT_WINDOW = 32_768;

    /** The smallest output limit Hephaestus works with: the summary of a long conversation is one reply of the model. */
    public static final int MIN_CONVERSATION_OUTPUT_TOKENS = 4_096;

    private ModelAssignmentLimits() {}

    /**
     * Why a model is too small for Hephaestus, worded for an administrator. A limit the model does not state is not checked.
     *
     * @return empty when the model is large enough
     */
    public static Optional<String> tooSmallForConversation(
            @Nullable Integer contextWindow, @Nullable Integer maxOutputTokens) {
        if (contextWindow != null && contextWindow < MIN_CONVERSATION_CONTEXT_WINDOW) {
            return Optional.of(
                    "Conversations need a model with a context window of at least %s tokens. This model has %s."
                            .formatted(tokens(MIN_CONVERSATION_CONTEXT_WINDOW), tokens(contextWindow)));
        }
        if (maxOutputTokens != null && maxOutputTokens < MIN_CONVERSATION_OUTPUT_TOKENS) {
            return Optional.of(
                    "Hephaestus needs a model that can write at least %s tokens in one reply, to summarize long conversations. This model allows %s."
                            .formatted(tokens(MIN_CONVERSATION_OUTPUT_TOKENS), tokens(maxOutputTokens)));
        }
        return Optional.empty();
    }

    private static String tokens(int count) {
        return String.format(Locale.ENGLISH, "%,d", count);
    }
}
