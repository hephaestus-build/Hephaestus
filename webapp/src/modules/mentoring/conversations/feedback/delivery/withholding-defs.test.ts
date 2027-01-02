import { describe, expect, it } from "vitest";

import {
	nothingPostedReason,
	reasonsInFamilies,
	withholdingFamily,
	withholdingReasonSentence,
} from "./withholding-defs";

const withheld = (stopReason: "WORK_COPY_OFF" | "NO_AI") => ({
	state: "WITHHELD" as const,
	stopReason,
});

describe("why a review posted nothing on the work", () => {
	it("gives the one reason that all of its feedback for the work shares", () => {
		expect(nothingPostedReason([withheld("WORK_COPY_OFF"), withheld("WORK_COPY_OFF")])).toBe(
			"Posting on the work is off here, so no copy went to the work.",
		);
	});

	it("points to the feedback when the reasons differ", () => {
		expect(nothingPostedReason([withheld("WORK_COPY_OFF"), withheld("NO_AI")])).toBe(
			"Each piece of withheld feedback gives its reason.",
		);
	});

	it.each([
		"DELIVERED",
		"READY",
		"AWAITING_APPROVAL",
		"UNCONFIRMED",
		"FAILED",
		"REPLACED",
	] as const)("says nothing while one of them is %s", (state) => {
		expect(
			nothingPostedReason([withheld("WORK_COPY_OFF"), { state, stopReason: null }]),
		).toBeUndefined();
	});

	it("says nothing about a review with no feedback for the work", () => {
		expect(nothingPostedReason([])).toBeUndefined();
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

it("says why feedback stopped once an admin marked a check behind it incorrect", () => {
	expect(withholdingReasonSentence("CHECK_MARKED_INCORRECT")).toBe(
		"A workspace admin marked a check behind it as incorrect, so nothing more of it was sent.",
	);
});
