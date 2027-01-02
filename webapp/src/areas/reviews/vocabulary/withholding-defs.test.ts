import { describe, expect, it } from "vitest";

import {
	feedbackSentence,
	feedbackSentences,
	feedbackSentenceAfterEarlyEnd,
	nothingPostedSentence,
	reasonsInFamilies,
	withholdingFamily,
	withholdingReasonSentence,
} from "./withholding-defs";

const withheld = (stopReason: "WORK_COPY_OFF" | "NO_AI") => ({
	state: "WITHHELD",
	stopReason,
});

describe("why a review posted nothing on the work", () => {
	it("gives the one reason that all of its feedback for the work shares", () => {
		expect(nothingPostedSentence([withheld("WORK_COPY_OFF"), withheld("WORK_COPY_OFF")])).toBe(
			"Nothing was posted on the work. Posting on the work is off here, so no copy went to the work.",
		);
	});

	it("points to the feedback when the reasons differ", () => {
		expect(nothingPostedSentence([withheld("WORK_COPY_OFF"), withheld("NO_AI")])).toBe(
			"Nothing was posted on the work. Each piece of withheld feedback gives its reason.",
		);
	});

	it.each(["DELIVERED", "READY", "AWAITING_APPROVAL", "UNCONFIRMED", "FAILED", "REPLACED"])(
		"says nothing while one of them is %s",
		(state) => {
			expect(
				nothingPostedSentence([withheld("WORK_COPY_OFF"), { state, stopReason: null }]),
			).toBeUndefined();
		},
	);

	it("says nothing about a review with no feedback for the work", () => {
		expect(nothingPostedSentence([])).toBeUndefined();
	});
});

describe("feedback withheld after a version check", () => {
	it("keeps a change to the practice out of the filter for changes to the work", () => {
		expect(reasonsInFamilies(["RESULT_OUTDATED"])).toStrictEqual(
			expect.arrayContaining([
				"PRACTICE_CHANGED",
				"WORK_AND_PRACTICE_CHANGED",
				"REVIEWED_VERSION_CHANGED",
			]),
		);
		expect(withholdingFamily("WORK_CHANGED")).toBe("WORK_MOVED_ON");
		expect(reasonsInFamilies(["WORK_MOVED_ON"])).not.toContain("PRACTICE_CHANGED");
	});

	it("attributes no change to the work or practice without a specific reason", () => {
		expect(withholdingReasonSentence("REVIEWED_VERSION_CHANGED")).toBe(
			"Hephaestus could not confirm that the check still applied, so it did not send this feedback.",
		);
	});
});

describe("feedback after a review", () => {
	it("makes no claim about a new outcome from a newer server", () => {
		expect(feedbackSentence({ work: "LATER_OUTCOME" }, "work")).toBeUndefined();
	});

	it("keeps one reason for staff, only while the comment has not been posted", () => {
		const reason = nothingPostedSentence([withheld("WORK_COPY_OFF")]);
		expect(feedbackSentence({ work: "NO_FEEDBACK" }, "work", reason)).toBe(reason);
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

it("says why feedback stopped once an admin marked a check behind it incorrect", () => {
	expect(withholdingReasonSentence("CHECK_MARKED_INCORRECT")).toBe(
		"A workspace admin marked a check behind it as incorrect, so nothing more of it was sent.",
	);
});
