import { describe, expect, it } from "vitest";

import {
	feedbackSentence,
	feedbackSentences,
	feedbackSentenceAfterEarlyEnd,
} from "./feedback-after-review";

describe("feedback after a review", () => {
	it("makes no claim about a new outcome from a newer server", () => {
		expect(feedbackSentence({ work: "LATER_OUTCOME" }, "work")).toBeUndefined();
	});

	it("gives staff the reason only while the comment has not been posted", () => {
		const reason = "Posting on the work is off here.";
		const nothing = "Nothing was posted on the work. Posting on the work is off here.";
		expect(feedbackSentence({ work: "NO_FEEDBACK" }, "work", reason)).toBe(nothing);
		expect(feedbackSentence(undefined, "work", reason)).toBe(nothing);
		expect(feedbackSentence({ work: "FEEDBACK" }, "work", reason)).toBe(
			"Hephaestus posted feedback on the work.",
		);
		expect(feedbackSentence({ work: "PENDING" }, "work", reason)).not.toContain(
			"Nothing was posted",
		);
	});

	it("keeps the comment separate from the reader's own feedback", () => {
		expect(feedbackSentence({ work: "NO_FEEDBACK", personal: "NOT_WRITTEN" }, "work")).toBe(
			"Hephaestus has no comment on the work to show here.",
		);
		expect(feedbackSentence({ work: "NO_FEEDBACK" }, "personal")).toBeUndefined();
		expect(feedbackSentence({ work: "NO_FEEDBACK", personal: "NOTHING_TO_SAY" }, "personal")).toBe(
			"Hephaestus has no private feedback to show for this review.",
		);
		expect(feedbackSentence({ work: "FEEDBACK", personal: "NO_FEEDBACK" }, "personal")).toBe(
			"Hephaestus has no private feedback from this review to show here.",
		);
	});

	it("gives no empty outcome as the result of a review that ended early", () => {
		const nothing = { work: "NO_FEEDBACK", personal: "NOTHING_TO_SAY" } as const;
		expect(feedbackSentenceAfterEarlyEnd(nothing, "work")).toBeUndefined();
		expect(feedbackSentenceAfterEarlyEnd(nothing, "personal")).toBeUndefined();
		expect(feedbackSentenceAfterEarlyEnd({ work: "FEEDBACK" }, "work")).toBe(
			"Hephaestus posted feedback on the work.",
		);
	});

	it("shows the missing model on the person's own feedback", () => {
		const feedback = { work: "NO_FEEDBACK", personal: "MODEL_UNAVAILABLE" } as const;
		expect(feedbackSentence(feedback, "personal")).toBe(
			"No model was available to write your feedback.",
		);
		expect(feedbackSentence(feedback, "work")).toBe(
			"Hephaestus has no comment on the work to show here.",
		);
	});
});

it("says a shared reason once and keeps two distinct failures", () => {
	const changed = { work: "WORK_CHANGED", personal: "WORK_CHANGED" } as const;
	expect(feedbackSentence(changed, "work")).toBe(
		"Nothing was posted on the work. The work changed during the review.",
	);
	expect(feedbackSentence(changed, "personal")).toBeUndefined();
	expect(feedbackSentence({ work: "NOT_WRITTEN", personal: "NOT_WRITTEN" }, "personal")).toBe(
		"Hephaestus could not write your private feedback.",
	);
});

it("tells only the person of a review where their personal feedback went", () => {
	const feedback = { work: "FEEDBACK", personal: "NOT_WRITTEN" } as const;
	expect(feedbackSentences(feedback, false)).toStrictEqual([feedbackSentence(feedback, "work")]);
	expect(feedbackSentences(feedback, true)).toStrictEqual([
		feedbackSentence(feedback, "work"),
		feedbackSentence(feedback, "personal"),
	]);
	expect(feedbackSentences(undefined, true)).toStrictEqual([]);
});
