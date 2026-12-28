/**
 * The first two guarantees in short form (`docs/contributor/practice-feedback-language.mdx`
 * § Guarantees). On sign-in, explain what Hephaestus reviews and that AI can be wrong (ADR 0124).
 *
 * The words live in their own module, without the docs link of `FeedbackTrustNote`, so the sign-in
 * window in the app shell can say them without moving the docs link into every page's first load.
 */
export const FEEDBACK_TRUST =
	"Feedback is about your work, without scores, grades or ranks. AI writes it and can make mistakes, so check it against your work.";
