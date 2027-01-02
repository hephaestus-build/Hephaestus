import { describe, expect, it } from "vitest";

import { learningKeyProblem, proposeLearningKey } from "./learning-key";

const none = new Set<string>();

describe("proposeLearningKey", () => {
	it("joins the words of the name with hyphens", () => {
		expect(proposeLearningKey("Keep the change reviewable")).toBe("keep-the-change-reviewable");
	});

	it("drops accents, signs and the hyphens at both ends", () => {
		expect(proposeLearningKey("  Révision: “ask early” (v2)! ")).toBe("revision-ask-early-v2");
	});

	it("proposes a key that the server accepts for a name of the longest length", () => {
		const key = proposeLearningKey(`${"word ".repeat(12)}abc ${"x".repeat(60)}`);
		expect(key).toBe(`${"word-".repeat(12)}abc`);
		expect(learningKeyProblem(key, none)).toBeNull();
	});

	it("proposes nothing for a name without a letter or a digit", () => {
		expect(proposeLearningKey("¿?")).toBe("");
	});
});

describe("learningKeyProblem", () => {
	it.each(["abc", "a1-b2", "x".repeat(64)])("accepts %s", (key) => {
		expect(learningKeyProblem(key, none)).toBeNull();
	});

	it.each(["", "ab", "x".repeat(65), "Abc", "a--b", "-abc", "abc-", "a b c", "a_b_c"])(
		"refuses “%s”",
		(key) => {
			expect(learningKeyProblem(key, none)).toMatch(/^Use 3 to 64/u);
		},
	);

	it("refuses a key that the workspace has", () => {
		expect(learningKeyProblem("ask-early", new Set(["ask-early"]))).toMatch(/has this key/u);
	});
});
