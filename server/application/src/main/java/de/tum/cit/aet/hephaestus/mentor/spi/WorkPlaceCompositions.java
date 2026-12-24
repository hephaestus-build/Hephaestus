package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The work place of a sealed review, for the mentor's work call (ADR 0121, ADR 0160): the composer's session over the
 * review's work-place handoff and the public history of Hephaestus's own copies on the work, and the check of the
 * model's answer against it. Nothing private reaches the session: a developer's private answer only leaves its point
 * out. Each read of the public history runs under the sealed job's copy admission and indexes the copies it read on the
 * job's receipt, so an erasure that follows finds them. Each method runs its own transactions; the caller holds none.
 */
public interface WorkPlaceCompositions {
    /**
     * The session of the review's work place, or empty when its handoff is gone or its copy authority is refused. The
     * points that the developer answered before the session's cutoff are left out, as the legacy composition leaves
     * them out. When that leaves nothing to compose, the review is quiet and no model is called.
     */
    Optional<Session> prompt(SealedReviewRef review);

    /**
     * Why the review's work place has no handoff by the seal's own rule: the item has no work place, or no admitted
     * public result is Not met. Empty when
     * the seal had a public Not met result to hand off, so the handoff expired or the seal could not build it. It tells
     * such a review from one whose handoff expired, also after retention deleted it.
     */
    Optional<Silence> silence(SealedReviewRef review);

    /**
     * Answers one tool call of a composer turn on a place of kind {@code place}, against the prompt it answered. A tool
     * that the gateway does not bind to that kind, or that the prompt does not offer, is refused, and so is a call whose
     * arguments fail the check. A checked answer is a draft that only a commit admits: nothing is stored.
     */
    Check call(PlaceKind place, SealedReviewRef review, Prompt prompt, String tool, String arguments);

    /** What the work place offers the mentor's work call. */
    sealed interface Session {
        /** A session to call the model with. */
        record Open(Prompt prompt) implements Session {}

        /**
         * Nothing is left to compose: the developer answered every point that the work place could raise before the
         * cutoff. The review is quiet, as a quiet answer leaves it, and these withheld drafts record that.
         */
        record Quiet(List<FeedbackDraft> drafts) implements Session {
            public Quiet {
                drafts = List.copyOf(drafts);
            }
        }
    }

    /**
     * Whether a prompt of the review may still be sent: the review's handoff is still there, and the sealed job's
     * receipt still vouches for every copy that the prompt read, so it is held and names no person erased since. Each
     * read indexed its copies on that receipt, so this is the check that no text in the prompt was erased after the
     * read. It runs in the caller's transaction, which holds the person-data copy fence, so an erasure that starts
     * after it waits for that transaction.
     */
    boolean vouches(SealedReviewRef review);

    /**
     * One session: the system and input text and the one tool the model may call.
     *
     * @param handoffDigest the digest of the handoff the session read, its basis edge
     * @param publicHistory the public history the session read, as the check reads it again
     * @param historyPeople everyone whose words that history can hold; null when not all of them are known
     * @param answerCutoff the database time before which an answer leaves its point out; the check reads the same
     */
    record Prompt(
            String system,
            String input,
            String toolName,
            String toolDescription,
            String toolParameters,
            String handoffDigest,
            String publicHistory,
            @Nullable String publicationContext,
            @Nullable List<PersonCopyIdentity> historyPeople,
            Instant answerCutoff)
            implements ReviewModelCalls.Prompt {
        public Prompt {
            historyPeople = historyPeople == null ? null : List.copyOf(historyPeople);
        }

        @Override
        public ReviewModelCalls.Session session() {
            return ReviewModelCalls.Session.WORK_PLACE;
        }
    }

    /** Why a work place has nothing to hand off. */
    enum Silence {
        /** No admitted result is Not met, as for an obvious pass. */
        NOTHING_TO_SAY,
        /**
         * A Not met result would reach the work, but it names no linked author, so it stays private. A review is
         * public only about a person whom Hephaestus knows.
         */
        NO_LINKED_AUTHOR,
        /**
         * A Not met result of a linked author would reach the work, but its practice's feedback mode or the workspace's
         * work copy setting keeps it off. The feedback is withheld by a setting, never a pass.
         */
        NOT_ENABLED,
        /** The reviewed item has no work place, as an issue or a pull request review: no result of it reaches the work. */
        NO_WORK_PLACE
    }

    /** What a check found. */
    sealed interface Check {
        /**
         * The answer composes this feedback; an empty list is a quiet review.
         *
         * @param draftId names the draft for the commit: the same tool and arguments on the same prompt name the same
         *     draft
         * @param advice what the composer may still improve, such as a note that repeats an earlier one; the answer
         *     stands without it
         */
        record Checked(String draftId, List<FeedbackDraft> drafts, List<String> advice) implements Check {
            public Checked {
                drafts = List.copyOf(drafts);
                advice = List.copyOf(advice);
            }

            public Checked(String draftId, List<FeedbackDraft> drafts) {
                this(draftId, drafts, List.of());
            }
        }

        /**
         * The answer was refused; nothing it composed may be kept.
         *
         * @param reason the step that refused it, a closed code that the request stores and the log names
         * @param errors what that step said, for the composer only: it can quote the model's answer, so it is never
         *     stored or logged
         * @param correctable whether another answer to the same prompt can pass
         */
        record Refused(CheckRefusal reason, List<String> errors, boolean correctable) implements Check {
            public Refused {
                errors = List.copyOf(errors);
            }

            public Refused(CheckRefusal reason, List<String> errors) {
                this(reason, errors, reason.isOfTheAnswer());
            }
        }
    }

    /** The step of {@link #call} that refused an answer. */
    enum CheckRefusal {
        /** The gateway does not bind the tool to the place's kind, or the prompt does not offer it. */
        TOOL_NOT_BOUND,
        /** The review's handoff or its sealed job is gone, or the prompt read another handoff. */
        PLACE_GONE,
        /** The arguments are not JSON. */
        NOT_JSON,
        /** The composer's own check refused the draft: its decisions, support, anchors or text. */
        DRAFT_INVALID,
        /** Preparing the draft refused its text. */
        TEXT_REFUSED,
        /** Preparing the draft found that it conflicts with the review's admission. */
        ADMISSION_CONFLICT,
        /** The sealed job's receipt no longer vouches for a copy that preparation read. */
        COPY_UNAVAILABLE,
        /** Another review communicated on the work after the prompt read its public history. */
        PUBLIC_HISTORY_CHANGED,
        /** A write on the work started without a known outcome, so its public history is not known. */
        PUBLIC_DELIVERY_UNRESOLVED;

        /** Whether the answer itself was refused. Every other step refuses whatever the model answers. */
        public boolean isOfTheAnswer() {
            return switch (this) {
                case NOT_JSON, DRAFT_INVALID, TEXT_REFUSED -> true;
                case TOOL_NOT_BOUND,
                        PLACE_GONE,
                        ADMISSION_CONFLICT,
                        COPY_UNAVAILABLE,
                        PUBLIC_HISTORY_CHANGED,
                        PUBLIC_DELIVERY_UNRESOLVED -> false;
            };
        }
    }
}
