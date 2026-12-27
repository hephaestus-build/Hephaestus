import { readFileSync } from "node:fs";
import { expect, it } from "vitest";
import { realPracticeDefinition } from "./practice-catalog";

it("renders the full shipped criteria, including the review instructions", () => {
	const source = readFileSync(
		"../server/application/src/main/resources/practices/decisions-and-documentation/published-decisions-name-the-alternatives/practice.md",
		"utf8",
	);
	expect(realPracticeDefinition.criteria).toBe(source.slice(source.indexOf("\n---\n") + 5, -1));
});
