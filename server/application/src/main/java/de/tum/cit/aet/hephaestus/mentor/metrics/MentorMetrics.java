package de.tum.cit.aet.hephaestus.mentor.metrics;

public final class MentorMetrics {

    /**
     * A mentor authority guard that a writer held, by guard, and by whether a later read found it free or it stayed
     * held.
     */
    public static final String AUTHORITY_BUSY = "mentor.authority.busy";

    /**
     * Seconds since the oldest mentor review work of a stage began to wait, by {@code stage}: {@code event}, a sealed
     * review whose event the intake has not opened, and {@code attempt}, a queued review attempt that no runner has
     * claimed. 0 when none waits, NaN before the first read. A failed read keeps the last value and
     * counts as {@link #REVIEW_WAITING_READ_FAILED}.
     */
    public static final String REVIEW_WAITING = "mentor.review.waiting";

    /** Reads of {@link #REVIEW_WAITING} that failed: the gauge then shows the last value that a read gave. */
    public static final String REVIEW_WAITING_READ_FAILED = "mentor.review.waiting.read.failed";

    /** Sealed reviews that the review intake took, by {@code disposition} and {@code reason}. */
    public static final String REVIEW_EVENT = "mentor.review.event";

    /** Review requests that ended, by {@code state}, {@code end_reason} and the {@code work} outcome code. */
    public static final String REVIEW_REQUEST_ENDED = "mentor.review.request.ended";

    /**
     * A step of the mentor's review pass that failed for one owner, by {@code step}: {@code intake}, {@code timeouts},
     * {@code run} or {@code team}. The next pass runs the step again.
     */
    public static final String REVIEW_PASS_FAILURES = "mentor.review.pass.failures";

    /**
     * A review request that the mentor settled, by its work {@code outcome}: the code that the request records, such as
     * {@code SUBMITTED}, {@code NOTHING_TO_SAY} or {@code SUPERSEDED}, and {@code NOT_RUN} for one that failed or ran out
     * of time.
     */
    public static final String REVIEW_OUTCOME = "mentor.review.outcome";

    /**
     * A review call that the model gateway refused, by {@code refusal}: the refusal that ended its attempt ({@code
     * limits_changed}, {@code provider_refused}, …), {@code passing} when a later claim calls again, or {@code page_}
     * and the advice outcome when only the practice-page call was refused and the work's feedback was kept.
     */
    public static final String REVIEW_CALL_REFUSED = "mentor.review.call.refused";

    /**
     * A request that ended {@code PROVIDER_UNAVAILABLE}: its claims ran out, and the AI provider failed the last call of
     * the last one. By {@code owner}: {@code person}, {@code work_place} or {@code team}. The refused calls before it
     * count as {@code passing} in {@link #REVIEW_CALL_REFUSED}.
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
     * A question outside a workspace that the mentor ended, by {@code outcome}: {@code ANSWERED}, {@code ANSWER_INVALID}
     * when both replies failed their check, or {@code NOT_ANSWERED} for every other end, such as a spent budget, a
     * withdrawn confirmation or a question that ran out of time. A question that its person stopped or deleted is not
     * counted.
     */
    public static final String PERSONAL_QUESTION = "mentor.personal.question";

    /**
     * A member's question in a team review's discussion whose commit ended it, by {@code outcome}: {@code ANSWERED}, an
     * answer that says the evidence does not settle the question ({@code CANNOT_SAY}), or {@code ANSWER_INVALID} when
     * both replies failed their checks.
     */
    public static final String TEAM_QUESTION = "mentor.team.question";

    /** A revisit of a team decision that a posted reply left out or that failed its check, by {@code reason}. */
    public static final String REVISIT_REFUSED = "mentor.review.revisit.refused";

    /** A mentor answer that the work place refused, by {@code refusal}: the step that refused it. */
    public static final String CHECK_REFUSED = "mentor.review.check.refused";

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

    private MentorMetrics() {}
}
