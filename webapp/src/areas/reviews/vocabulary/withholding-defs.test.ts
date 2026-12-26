import { describe, expect, it } from "vitest";

import {
	nothingPostedSentence,
	reasonsInFamilies,
	withholdingFamily,
	withholdingReasonSentence,
} from "./withholding-defs";

const withheld = (stopReason: "WORK_COPY_OFF" | "NOT_SENT_AGAIN") => ({
	state: "WITHHELD",
	stopReason,
});

describe("why a review posted nothing on the work", () => {
	it("gives the one reason that all of its feedback for the work shares", () => {
		expect(nothingPostedSentence([withheld("WORK_COPY_OFF"), withheld("WORK_COPY_OFF")])).toBe(
			"Nothing was posted on the work. Posting on the work is off here, so no copy went to the work.",
		);
	});

	it("does not say why when the reason can be private", () => {
		expect(nothingPostedSentence([withheld("NOT_SENT_AGAIN")])).toBe(
			"Nothing was posted on the work. Hephaestus does not show the reason here.",
		);
	});

	it("points to the feedback when the reasons differ", () => {
		expect(nothingPostedSentence([withheld("WORK_COPY_OFF"), withheld("NOT_SENT_AGAIN")])).toBe(
			"Nothing was posted on the work. The withheld feedback gives each reason that Hephaestus shows here.",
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
			"Hephaestus could not confirm that the result still applied, so it did not send this feedback.",
		);
	});
});
