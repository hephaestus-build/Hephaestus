package de.tum.cit.aet.hephaestus.mentor.metrics;

public final class MentorMetrics {

    /**
     * A mentor authority guard that a writer held, by guard, and by whether a later read found it free or it stayed
     * held.
     */
    public static final String AUTHORITY_BUSY = "mentor.authority.busy";

    /** Sealed reviews that the review intake took, by {@code disposition} and {@code reason}. */
    public static final String REVIEW_EVENT = "mentor.review.event";

    /** A board review failed during the scheduled pass or during an attempt. */
    public static final String REVIEW_PASS_FAILURES = "mentor.review.pass.failures";

    /** Board calls that the gateway refused, by the refusal that ended the attempt or passing for a retry. */
    public static final String REVIEW_CALL_REFUSED = "mentor.review.call.refused";

    /**
     * A review call that the AI provider failed: no connection, a stall, HTTP 408, 429 or 5xx, or a pause of the
     * connection after such failures. The board owns the call. It counts
     * while the request still waits for the provider. The call also counts as {@code passing} in {@link
     * #REVIEW_CALL_REFUSED}.
     */
    public static final String PROVIDER_UNAVAILABLE = "mentor.request.provider.unavailable";

    /**
     * A person's question that ended {@code ALREADY_ANSWERED} because its commit or claim found that another Slack post
     * already answers its source.
     */
    public static final String ALREADY_ANSWERED = "mentor.requests.already.answered";

    /**
     * An answer effect whose committed answer text was missing at the proof. The proof refuses it and never renders it.
     * The commit writes the text with the effect, so any count is a defect.
     */
    public static final String ANSWER_TEXT_MISSING = "mentor.effect.answer.missing";

    /**
     * A board seal post whose request the commit settled, by {@code outcome}: {@code WRITTEN}, or the code of a post that
     * stayed silent, such as {@code NOTHING_TO_SAY}, {@code NOT_ENABLED}, {@code ANSWER_INVALID}, {@code TOO_LARGE} or {@code OUTPUT_LIMIT}.
     */
    public static final String BOARD_POST = "mentor.review.board.post";

    /** A board post's reply that its check refused, by {@code reason}; {@code NO_CALL} when it did not call the tool. */
    public static final String BOARD_REPLY_REFUSED = "mentor.review.board.reply.refused";

    /** Board replies that break the tool schema, by part and rule. */
    public static final String BOARD_REPLY_SHAPE = "mentor.review.board.reply.shape";

    /** Deletes of Hephaestus's own Slack replies for an erasure, by {@code outcome} and {@code code}. */
    public static final String ERASED_REPLY_DELETES = "person.data.slack.reply.deletes";

    /** Reviews that recorded a failure to write feedback. */
    public static final String REVIEW_FEEDBACK_FAILED = "practice.review.feedback.failed";

    private MentorMetrics() {}
}
