package de.tum.cit.aet.hephaestus.mentor.feedback.text;

import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.io.Serial;
import org.jspecify.annotations.Nullable;

/**
 * A composed text breaks the feedback text policy, so nothing was prepared. It names the rule and the field, never the
 * text, so the composer can rewrite that text and send the package again.
 */
public class FeedbackTextRefusedException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final FeedbackDestination destination;
    private final String rule;
    private final String field;
    private final @Nullable String kind;

    public FeedbackTextRefusedException(FeedbackDestination destination, String rule, String field) {
        this(destination, rule, field, null);
    }

    /** {@code kind} names the kind of a refused credential, never its value. */
    public FeedbackTextRefusedException(
            FeedbackDestination destination, String rule, String field, @Nullable String kind) {
        super("A composed feedback text breaks the text policy: " + rule + (kind == null ? "" : " (" + kind + ")")
                + " in " + field);
        this.destination = destination;
        this.rule = rule;
        this.field = field;
        this.kind = kind;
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

    /** What the model must rewrite: it names the rule, the kind and the field, never the text. */
    public String correction() {
        return FeedbackTextPolicy.correction(rule, field, kind);
    }

    /** The kind of the credential that the text repeats, such as "GitHub token"; null for every other rule. */
    public @Nullable String kind() {
        return kind;
    }
}
