import { describe, expect, it } from "vitest";

import { entryLabel } from "./learning-entry";

describe("entryLabel", () => {
	it.each([
		[{ kind: "OUTCOME", type: "COMPETENCY" }, "Competency"],
		[{ kind: "OUTCOME", type: "LEARNING_OUTCOME" }, "Learning outcome"],
		[{ kind: "ACTIVITY", type: null }, "Activity"],
		[{ kind: "RESOURCE", type: "PRACTICE" }, "Practice"],
	])("names %o by its type, and an activity by its kind", (entry, label) => {
		expect(entryLabel(entry)).toBe(label);
	});

	it("shows a type that a newer server added by its name", () => {
		expect(entryLabel({ kind: "RESOURCE", type: "WORKED_EXAMPLE" })).toBe("Worked example");
	});
});
