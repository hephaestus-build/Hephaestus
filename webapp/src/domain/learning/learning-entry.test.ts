import { describe, expect, it } from "vitest";

import { kindLabel } from "./learning-entry";

describe("kindLabel", () => {
	it("names the two kinds of today", () => {
		expect(kindLabel("COMPETENCY")).toBe("Competency");
		expect(kindLabel("PRACTICE")).toBe("Practice");
	});

	it("shows a kind that a newer server added by its name", () => {
		expect(kindLabel("WORKED_EXAMPLE")).toBe("Worked example");
	});
});
