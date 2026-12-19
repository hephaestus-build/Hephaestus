package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

/**
 * Why a guardrail refused a copy on the work. The composer returns {@link #toModel()} to the model, which rewrites the
 * copy once.
 *
 * @param detail what the refusal names: a problem or result the copy cited, a part such as {@code parts[1]}, or main's
 *     stop reason. It never names anything that the copy did not cite and the work may not show.
 */
public record GuardrailRefusal(Reason reason, String detail) {

    /** The four guardrails of ADR 0121 decision 7. */
    public enum Check {
        DESTINATION,
        REFERENCE,
        REQUIRED_PROBLEM,
        MARKDOWN
    }

    public enum Reason {
        /** Main's eligibility refuses a copy on this work now: not the author, closed, a draft, or a repeat. */
        WORK_INELIGIBLE(Check.DESTINATION, "The work takes no copy now"),
        /** No problem of the review may appear on the work: each practice's feedback mode keeps it off. */
        NOTHING_FOR_THE_WORK(Check.DESTINATION, "No problem of this review may appear on the work"),
        /** The copy cites a problem that is not in the eligible set. */
        OUTSIDE_ELIGIBLE_SET(Check.REFERENCE, "The copy cites a problem that it may not state"),
        /**
         * The copy cites a problem of the review that a reader of the work may not read. The model reads the same text
         * as for {@link #OUTSIDE_ELIGIBLE_SET}, so the refusal tells it nothing about a problem it may not see.
         */
        NOT_READABLE_ON_WORK(Check.REFERENCE, OUTSIDE_ELIGIBLE_SET.text),
        /** An outcome or delivery statement differs from the server's rows. */
        STATEMENT_CONTRADICTS_FACTS(Check.REFERENCE, "The copy states a fact that the server's records do not hold"),
        /** The public history that the copy was composed from changed. */
        PUBLICATION_CHANGED(Check.REFERENCE, "Hephaestus's copies on the work changed since the copy was composed"),
        REQUIRED_PROBLEM_MISSING(Check.REQUIRED_PROBLEM, "The copy leaves out a Critical or Major problem"),
        REQUIRED_PROBLEM_NOT_FIRST(
                Check.REQUIRED_PROBLEM, "A Critical or Major problem comes after a problem of lower severity"),
        REQUIRED_PROBLEM_NOT_VERBATIM(
                Check.REQUIRED_PROBLEM,
                "A Critical or Major problem lacks its stored label or statement, word for word and not struck"
                        + " (write each tilde of it as code, and keep a space or punctuation around it)"),
        EMPTY_AFTER_SANITIZE(Check.MARKDOWN, "A part of the copy is empty once unsafe Markdown is dropped"),
        /** Each pass of the sanitizer still changed the part, so no output is safe to post. */
        MARKDOWN_UNSETTLED(
                Check.MARKDOWN,
                "A part of the copy changes each time unsafe Markdown is escaped (write it more plainly)");

        private final Check check;
        private final String text;

        Reason(Check check, String text) {
            this.check = check;
            this.text = text;
        }

        public Check check() {
            return check;
        }
    }

    /** The refusal as the model reads it. */
    public String toModel() {
        return reason.text + ": " + detail + ".";
    }
}
