/**
 * The first two guarantees in short form (`docs/contributor/practice-feedback-language.mdx`
 * § Guarantees). Every first-contact surface says that Hephaestus is software and can be wrong
 * (ADR 0124). The landing page, About, the sign-in page and the sign-in window say it in these words.
 * The consent page, the extension and its store listing say it in their own.
 *
 * The words live in their own module, without the docs link of `FeedbackTrustNote`, so the sign-in
 * window in the app shell can say them without moving the docs link into every page's first load.
 */
export const FEEDBACK_TRUST =
	"Feedback is about your work, without scores, grades or ranks. AI writes it and can make mistakes, so check it against your work.";
