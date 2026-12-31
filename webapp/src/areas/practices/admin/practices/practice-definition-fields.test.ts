import { assert, expect, it } from "vitest";
import type { PracticeDefinition } from "@/api/types.gen";
import { catalogPracticeDefinition } from "@/areas/practices/admin/catalog/fixtures";
import { practiceVersionFields } from "@/areas/practices/admin/catalog/hephaestus-version-fields";
import { mockPullRequestItemType } from "@/areas/practices/admin/practice-editor/fixtures";
import { definitionOf, mockPracticeDefinitionOptions } from "@/mocks/fixtures/practice";
import { definitionFieldText, definitionDifferences } from "./practice-definition-fields";

const { reads } = catalogPracticeDefinition();
const appliesWhen = { anyOf: [{ changedPath: ["**/*.ts"] }], otherwise: "No code changed" };
const base = catalogPracticeDefinition({ appliesWhen });
const changes = {
	merged: { appliesWhen: { ...appliesWhen, anyOf: [...appliesWhen.anyOf, { merged: true }] } },
	sources: { reads: { sources: [] } },
	extensions: { reads: { ...reads, extensions: [".java", ".ts"] } },
} satisfies Record<string, Partial<PracticeDefinition>>;
const preview = (definition: PracticeDefinition) =>
	practiceVersionFields(definition, "scm.pull_request", mockPracticeDefinitionOptions);
it.each(Object.entries(changes))("shows a change to %s in both comparisons", (_name, patch) => {
	const offered = { ...base, ...patch };
	const [field] = definitionDifferences(base, offered);
	assert(field);
	expect(definitionFieldText(offered, field)).not.toBe(definitionFieldText(base, field));
	expect(preview(offered)).not.toStrictEqual(preview(base));
});

it("names known read sources in the instance default and keeps unknown identifiers", () => {
	const sources = [
		{ source: "scm.repository.tree", need: "COMPLETE" },
		{ source: "other.source", need: "OPTIONAL" },
	] satisfies PracticeDefinition["reads"]["sources"];
	const fields = preview({ ...base, reads: { ...reads, sources } });
	const value = fields.find((field) => field.label === "Reads")?.value;
	expect(value).toContain("Repository files and history (required in full)");
	expect(value).toContain("other.source (optional)");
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
