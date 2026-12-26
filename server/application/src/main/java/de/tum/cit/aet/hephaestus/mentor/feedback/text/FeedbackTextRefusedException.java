package de.tum.cit.aet.hephaestus.mentor.feedback.text;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import java.io.Serial;
import org.jspecify.annotations.Nullable;

/**
 * A composed text breaks the feedback text policy, so nothing was prepared. The message names no part of the text,
 * because a log can hold it. The correction can name numbers of the text, so it goes only to the model that wrote it.
 */
public class FeedbackTextRefusedException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final FeedbackDestination destination;
    private final String rule;
    private final String field;
    private final @Nullable String kind;
    private final String correction;

    public FeedbackTextRefusedException(FeedbackDestination destination, FeedbackTextPolicy.Refusal refusal) {
        this(destination, refusal.rule().name(), refusal.field(), refusal.kind(), refusal.correction());
    }

    /** For a rule outside {@link FeedbackTextPolicy.Rule}, such as {@code ONLY_REVIEW_TERMS}. */
    public FeedbackTextRefusedException(FeedbackDestination destination, String rule, String field) {
        this(destination, rule, field, null, FeedbackTextPolicy.correction(rule, field, null));
    }

    private FeedbackTextRefusedException(
            FeedbackDestination destination, String rule, String field, @Nullable String kind, String correction) {
        super("A composed feedback text breaks the text policy: " + rule + (kind == null ? "" : " (" + kind + ")")
                + " in " + field);
        this.destination = destination;
        this.rule = rule;
        this.field = field;
        this.kind = kind;
        this.correction = correction;
    }

    public FeedbackDestination destination() {
        return destination;
    }

    /** A {@code FeedbackTextPolicy.Rule} name, or {@code ONLY_REVIEW_TERMS} for a note that cleaning would empty. */
    public String rule() {
        return rule;
    }

    public String field() {
        return field;
    }

    /** What the model must rewrite, as {@link FeedbackTextPolicy.Refusal} says it: only for the model. */
    public String correction() {
        return correction;
    }

    /** The kind of the credential that the text repeats, such as "GitHub token"; null for every other rule. */
    public @Nullable String kind() {
        return kind;
    }
}
