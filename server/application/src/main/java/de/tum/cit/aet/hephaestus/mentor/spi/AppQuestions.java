package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Takes the questions that a person asks in the app outside a workspace. A question is stored before anything is shown,
 * and it opens one request. The same client event id returns the first question and changes nothing, so a retry never
 * asks twice; a question that was deleted stays deleted.
 */
public interface AppQuestions {
    /** The most code points that one question has. */
    int MAX_TEXT = 4_000;

    /** The most questions of one person that wait for their answers at once. */
    int MAX_WAITING = 3;

    /**
     * Stores the question and opens its request, in a transaction of its own.
     *
     * @throws IllegalArgumentException when the text is blank, longer than {@link #MAX_TEXT}, or cannot be stored
     */
    Ask ask(long account, UUID clientEventId, String text);

    /** Stops the person's own question when it still waits for its answer. False when the person has no such question. */
    boolean stop(long account, UUID questionId);

    /**
     * Deletes the person's own question with its answer and with each later answer that read one of them, and fences its
     * request, so no answer is stored after it. The later questions stay. False when the person has no such question.
     */
    boolean delete(long account, UUID questionId);

    /** Deletes every question of the person's own conversation as {@link #delete} does. False when there is none. */
    boolean deleteConversation(long account);

    /** The person's questions and their answers in every place, for their own export. */
    List<Message> messages(long account);

    /**
     * @param workspace {@code null} in the person's own place
     * @param surface {@code APP} or {@code SLACK}
     */
    record Message(
            @Nullable String workspace,
            UUID conversationId,
            String surface,
            boolean answer,
            String text,
            Instant writtenAt) {
        @Override
        public String toString() {
            return "Message[conversationId=" + conversationId + ", answer=" + answer + "]";
        }
    }

    /** What an ask did. */
    sealed interface Ask {
        /** The question is stored. {@code replayed} when an earlier ask with the same id stored it. */
        record Asked(UUID requestId, UUID questionId, boolean replayed) implements Ask {}

        /** Hephaestus cannot answer the person outside a workspace now; nothing was stored. */
        record NotReady(PersonalReadiness reason) implements Ask {}

        /** {@link #MAX_WAITING} questions of the person still wait for their answers; nothing was stored. */
        record TooManyWaiting() implements Ask {}

        /** The client event id belongs to another question, or to one that was deleted; nothing was stored. */
        record IdReused() implements Ask {}

        /** The person's data is erased or is being erased, or the account may not ask; nothing was stored. */
        record Unavailable() implements Ask {}

        /** A writer holds the account; nothing was stored. Not a refusal: ask again shortly. */
        record Busy() implements Ask {}
    }
}
