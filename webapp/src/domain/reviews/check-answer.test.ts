import { describe, expect, it } from "vitest";

import { inconclusiveNote, noAnswer, optionDef, resultDef } from "./check-answer";

describe("an answer that this build does not name", () => {
	it("reads a new status as unknown, and never as an answer or as a question that does not apply", () => {
		expect(resultDef(noAnswer("POSTPONED")).label).toBe("Unknown");
	});

	it("keeps a new reason out of the note of a Check that could not be determined", () => {
		const result = noAnswer("INCONCLUSIVE", "QUOTA_SPENT");
		expect(resultDef(result).label).toBe("Could not determine");
		expect(inconclusiveNote(result)).toBeUndefined();
	});

	it("gives a new interpretation the look of an answer without one", () => {
		const option = { key: "above", label: "Above" };
		expect(optionDef({ ...option, interpretation: "EXCEEDED" })).toStrictEqual(optionDef(option));
	});
});
