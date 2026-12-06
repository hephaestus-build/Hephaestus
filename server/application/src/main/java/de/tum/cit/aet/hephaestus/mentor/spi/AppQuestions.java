package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Takes a person's question in the app, in their own conversation or in their conversation in a workspace. A question is stored before anything is shown, and it opens one request. The same client
 * event id returns the first question and changes nothing, so a retry never asks twice; a question that was deleted
 * stays deleted. No call refuses with a reason it should not show: an authority it cannot prove is {@link
 * Ask.Unavailable}, and a guard that a writer holds is {@link Ask.Busy}, which is no refusal.
 */
public interface AppQuestions {
    Ask ask(Question question);

    /** Stops a live request of the person's own app place in the caller's owner-bound transaction. */
    boolean stopPersonal(long verifiedAccountId, UUID requestId);

    /**
     * Deletes the person's own question with what Hephaestus derived from it: its answer, and the questions of its
     * thread with theirs. Each one's request is fenced, so nothing more is sent for it. The account mount also accepts
     * a question kept after its workspace was purged. False for an id that does not match the account and mount.
     */
    boolean delete(long verifiedAccountId, @Nullable Long mount, UUID questionId);

    /**
     * Deletes the person's whole conversation in this mount: every question with what Hephaestus derived from it, and
     * the place. Each request is fenced, so nothing more is sent for it. Each source keeps its tombstone, which holds no
     * words, so a retried client event id does not ask again. False when the person has no conversation there.
     */
    boolean deleteConversation(long verifiedAccountId, @Nullable Long mount);

    /**
     * @param mount null for the person's own conversation, else the workspace of the workspace route
     * @param clientEventId the id that the app chose for this message
     * @param parentQuestionId the top-level question whose thread this question is in; only in a workspace
     * @param pageContext the page that the person asked from, as a label; it grants no access
     */
    record Question(
            long verifiedAccountId,
            @Nullable Long mount,
            UUID clientEventId,
            String text,
            @Nullable UUID parentQuestionId,
            @Nullable String pageContext) {
        public static final int MAX_PAGE_CONTEXT = 500;

        public Question {
            if (text.isBlank()) throw new IllegalArgumentException("A question has words");
            if (pageContext != null && pageContext.length() > MAX_PAGE_CONTEXT) {
                throw new IllegalArgumentException("A page context has at most " + MAX_PAGE_CONTEXT + " characters");
            }
        }
    }

    /** What an ask did. */
    sealed interface Ask {
        /** The question is stored, and its request is open or settled. {@code replayed} when an earlier ask stored it. */
        record Asked(UUID requestId, UUID questionId, UUID placeId, boolean replayed) implements Ask {}

        /** The person's own conversation cannot run on the personal model now; nothing was stored. */
        record Refused(PersonalReadiness reason) implements Ask {}

        /** The ask breaks a rule of the conversation; nothing was stored. */
        record Rejected(Rejection reason) implements Ask {}

        /** An authority that the ask needs is missing; nothing was stored. One fixed result, never a reason. */
        record Unavailable() implements Ask {}

        /** A writer held an authority guard through every read; nothing was stored. Not a refusal: ask again shortly. */
        record Busy() implements Ask {}
    }

    enum Rejection {
        /** The client event id belongs to another question, or to a question that was deleted. */
        REQUEST_ID_REUSED,
        /** The parent is not a top-level question of this conversation, or the conversation has no threads. */
        NOT_A_THREAD_PARENT,
        /** The person's data was erased, or is being erased. */
        PERSON_ERASED
    }
}
