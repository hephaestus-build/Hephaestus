package de.tum.cit.aet.hephaestus.mentor.metrics;

public final class MentorMetrics {

    /**
     * A mentor authority guard that a writer held, by guard, and by whether a later read found it free or it stayed
     * held.
     */
    public static final String AUTHORITY_BUSY = "mentor.authority.busy";

    /** Sealed reviews that the review intake took, by {@code disposition} and {@code reason}. */
    public static final String REVIEW_EVENT = "mentor.review.event";

    /** A team review failed during the scheduled pass or during an attempt. */
    public static final String REVIEW_PASS_FAILURES = "mentor.review.pass.failures";

    /** Team calls that the gateway refused, by the refusal that ended the attempt or passing for a retry. */
    public static final String REVIEW_CALL_REFUSED = "mentor.review.call.refused";

    /**
     * A review call that the AI provider failed: no connection, a stall, HTTP 408, 429 or 5xx, or a pause of the
     * connection after such failures. The team owns the call. It counts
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
     * A team seal post whose request the commit settled, by {@code outcome}: {@code WRITTEN}, or the code of a post that
     * stayed silent, such as {@code NOTHING_TO_SAY}, {@code NOT_ENABLED}, {@code ANSWER_INVALID}, {@code TOO_LARGE} or {@code OUTPUT_LIMIT}.
     */
    public static final String TEAM_POST = "mentor.review.team.post";

    /**
     * A member's question in a team review's discussion whose commit ended it, by {@code outcome}: {@code ANSWERED}, an
     * answer that says the evidence does not settle the question ({@code CANNOT_SAY}), or {@code ANSWER_INVALID} when
     * both replies failed their checks.
     */
    public static final String TEAM_QUESTION = "mentor.team.question";

    /** A revisit of a team decision that a posted reply left out or that failed its check, by {@code reason}. */
    public static final String REVISIT_REFUSED = "mentor.review.revisit.refused";

    /** A team post's reply that its check refused, by {@code reason}; {@code NO_CALL} when it did not call the tool. */
    public static final String TEAM_REPLY_REFUSED = "mentor.review.team.reply.refused";

    /** A guidance entry of a posted team reply that its check left out, by {@code reason}. */
    public static final String TEAM_GUIDANCE_INVALID = "mentor.review.team.guidance.invalid";

    /**
     * The choice of a posted team reply that its check dropped, by {@code reason}: {@code MALFORMED}, {@code
     * NO_CITATION}, {@code UNKNOWN_CITATION}, {@code MEMBER_NAME} or {@code GRADE_WORD}. The post went out without it.
     */
    public static final String TEAM_CHOICE_DROPPED = "mentor.review.team.choice.dropped";

    /**
     * A posted team reply that offered no choice although its packet named problems that leave the team one. The model
     * found no real choice between strategies. It is not a failure: {@link #TEAM_CHOICE_DROPPED} counts a choice that
     * the check dropped.
     */
    public static final String TEAM_CHOICE_DECLINED = "mentor.review.team.choice.declined";

    /**
     * A team reply, choice, revisit or guidance entry that breaks the shape of the mentor's tool, by the top-level
     * {@code part} of the reply and the {@code rule} it breaks. It counts the malformed replies that {@link
     * #TEAM_REPLY_REFUSED} counts, and the malformed choice, revisits and guidance entries that a posted reply leaves
     * out.
     */
    public static final String TEAM_REPLY_SHAPE = "mentor.review.team.reply.shape";

    /** Each guardrail check of a copy on the work, by {@code outcome}: the guardrail that refused it, or {@code passed}. */
    public static final String COPY_GUARDRAIL_CHECKS = "practice.copy.guardrail.checks";

    /** Deletes of Hephaestus's own Slack replies for an erasure, by {@code outcome} and {@code code}. */
    public static final String ERASED_REPLY_DELETES = "person.data.slack.reply.deletes";

    private MentorMetrics() {}
}
