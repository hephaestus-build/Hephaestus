package de.tum.cit.aet.hephaestus.mentor.feedback.text;

import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.io.Serial;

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

    public FeedbackTextRefusedException(FeedbackDestination destination, String rule, String field) {
        super("A composed feedback text breaks the text policy");
        this.destination = destination;
        this.rule = rule;
        this.field = field;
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

    /** What the model must rewrite: it names the rule and the field, never the text. */
    public String correction() {
        String broken = switch (rule) {
            case "LINK" -> "has a link that no cited quote supplies. Write no links: Hephaestus adds its own";
            case "COUNT" ->
                "states a number that no cited quote supplies. Leave the count out, or state only a number that a cited quote has";
            case "MENTION" ->
                "has an @-mention or Slack mention. Mention no one, and put code such as `@Override` in backticks";
            case "HTML" -> "has raw HTML. Put code such as `List<String>` in backticks";
            case "IMAGE" -> "has an image. Write no images";
            case "HIDDEN_CHARACTER" -> "has a hidden or direction-changing character. Remove it";
            case "ONLY_REVIEW_TERMS" ->
                "has only sentences with internal review terms, such as a severity or a threshold, which Hephaestus removes. Say what to change in the work";
            default -> "breaks the feedback text rules";
        };
        String name;
        if (field.equals("summary")) name = "The summary";
        else if (field.startsWith("notes[") && field.endsWith("]"))
            name = "Inline note " + (Integer.parseInt(field.substring(6, field.length() - 1)) + 1);
        else name = "The card's " + (field.equals("page.nextStep") ? "next step" : field.replaceFirst("^page\\.", ""));
        return name + " " + broken + ".";
    }
}
