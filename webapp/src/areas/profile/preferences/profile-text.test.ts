import { describe, expect, it } from "vitest";

import { labelOf, wordsOf } from "./profile-text";

const goal = {
	id: "goal-1",
	revision: 1,
	startedBy: "PERSON",
	state: "ACTIVE",
	competency: { key: "testing", name: "Testing", workspaceSlug: "course" },
} as const;

describe("the text of a goal", () => {
	it("is the name of its competency when the person wrote no words", () => {
		expect(labelOf({ kind: "goal", saved: goal })).toBe("Testing");
		// The dialog must not offer the name as the person's own words.
		expect(wordsOf({ kind: "goal", saved: goal })).toBe("");
	});
});
