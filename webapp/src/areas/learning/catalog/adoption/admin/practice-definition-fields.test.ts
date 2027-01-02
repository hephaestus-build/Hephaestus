import { assert, expect, it } from "vitest";
import type { PracticeDefinition } from "@/api/types.gen";
import { mockPullRequestItemType } from "@/areas/learning/material/admin/fixtures";
import { definitionOf } from "@/mocks/fixtures/practice";
import { definitionFieldText, definitionDifferences } from "./practice-definition-fields";

const { reads } = definitionOf();
const appliesWhen = { anyOf: [{ changedPath: ["**/*.ts"] }], otherwise: "No code changed" };
const base = definitionOf({ appliesWhen });
const changes = {
	merged: { appliesWhen: { ...appliesWhen, anyOf: [...appliesWhen.anyOf, { merged: true }] } },
	sources: { reads: { sources: [] } },
	extensions: { reads: { ...reads, extensions: [".java", ".ts"] } },
} satisfies Record<string, Partial<PracticeDefinition>>;

it.each(Object.entries(changes))("shows a change to %s in the comparison", (_name, patch) => {
	const offered = { ...base, ...patch };
	const [field] = definitionDifferences(base, offered);
	assert(field);
	expect(definitionFieldText(offered, field)).not.toBe(definitionFieldText(base, field));
});

it("uses the practice labels for draft events, states and sources and keeps unknown codes", () => {
	const definition = definitionOf({
		appliesWhen: {
			anyOf: [{ hasItems: "scm.review-threads" }, { hasItems: "unknown.source" }],
			otherwise: "No threads.",
		},
		reads: {
			...reads,
			sources: [
				{ source: "scm.linked-work-items", need: "OPTIONAL" },
				{ source: "other.source", need: "REQUIRED" },
			],
		},
	});
	expect(definitionFieldText(definition, "APPLIES_WHEN", mockPullRequestItemType)).toBe(
		"Has items in “Review threads”\nHas items in “unknown.source”\nOtherwise: No threads.",
	);
	expect(definitionFieldText(definition, "REVIEW_ON", mockPullRequestItemType)).toBe(
		"Opened\nMarked ready for review\nDraft status: Ready for review",
	);
	expect(definitionFieldText(definition, "READS", mockPullRequestItemType)).toContain(
		"Linked work items (optional)\nother.source (required)",
	);
});
