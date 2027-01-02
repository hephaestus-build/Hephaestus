import type { ReviewFeedbackOutcomeSchema } from "@/api/schemas.gen";
import type { FeedbackAfterReview } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";

/** The review ended and no comment went to the work. A reason follows it. */
const NOTHING_POSTED = "Nothing was posted on the work.";

/** The text on the work and the reader's own text have separate destinations. */
const FEEDBACK_WORDS = {
	FEEDBACK: {
		work: "Hephaestus posted feedback on the work.",
		personal: "Hephaestus wrote feedback for you.",
	},
	PENDING: {
		work: "Hephaestus has not confirmed a comment on the work yet.",
		personal: "Your feedback is still pending.",
	},
	NO_FEEDBACK: {
		work: "Hephaestus has no comment on the work to show here.",
		personal: "Hephaestus has no private feedback from this review to show here.",
	},
	NOT_WRITTEN: {
		work: "Hephaestus could not write its comment on the work.",
		personal: "Hephaestus could not write your private feedback.",
	},
	REVIEW_NOT_FINISHED: "The review stopped before it finished.",
	NEWER_REVIEW: "A newer review took its place.",
	WORK_CHANGED: "The work changed during the review.",
	CHECKS_ONLY: "This review records checks only.",
	MODEL_UNAVAILABLE: "No model was available to write your feedback.",
	WORK_ONLY: "This review gives feedback only on the work.",
	PERSON_ONLY: "This review gives private feedback only.",
	NOTHING_TO_SAY: "Hephaestus has no private feedback to show for this review.",
	NOT_ENABLED: "Private feedback was turned off for this work.",
	NO_LINKED_AUTHOR: "Hephaestus could not link the author to an account.",
	PERSON_NOT_ELIGIBLE: "You could not receive private feedback at the time of this review.",
} satisfies Record<
	(typeof ReviewFeedbackOutcomeSchema.examples)[number],
	string | Record<"work" | "personal", string>
>;

/**
 * What became of the feedback for one destination. `withheldReason` says why the work got nothing,
 * for staff. It counts only while no other outcome is known.
 */
export function feedbackSentence(
	feedback: FeedbackAfterReview | null | undefined,
	destination: "work" | "personal",
	withheldReason?: string,
): string | undefined {
	const outcome = feedback?.[destination];
	if (
		destination === "work" &&
		withheldReason !== undefined &&
		(outcome === undefined || outcome === "NO_FEEDBACK")
	) {
		return `${NOTHING_POSTED} ${withheldReason}`;
	}
	if (outcome === undefined) {
		return undefined;
	}
	const words = definitionFor(FEEDBACK_WORDS, outcome, undefined);
	if (words === undefined) {
		return undefined;
	}
	if (typeof words !== "string") {
		return words[destination];
	}
	// A reason shared by both destinations already follows the work sentence.
	if (destination === "personal" && feedback?.work === outcome) {
		return undefined;
	}
	return destination === "work" ? `${NOTHING_POSTED} ${words}` : words;
}

/** One sentence for each destination that has one. Only the person of a review reads about the personal one. */
export function feedbackSentences(
	feedback: FeedbackAfterReview | null | undefined,
	personal: boolean,
): string[] {
	return [
		feedbackSentence(feedback, "work"),
		personal ? feedbackSentence(feedback, "personal") : undefined,
	].filter((sentence) => sentence !== undefined);
}

/** A review that ended early has no result, and "nothing to show" would read like one. */
export function feedbackSentenceAfterEarlyEnd(
	feedback: FeedbackAfterReview | null | undefined,
	destination: "work" | "personal",
): string | undefined {
	const outcome = feedback?.[destination];
	return outcome === "NO_FEEDBACK" || outcome === "NOTHING_TO_SAY"
		? undefined
		: feedbackSentence(feedback, destination);
}
