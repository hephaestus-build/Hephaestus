import { globSync, readFileSync } from "node:fs";

import { describe, expect, it } from "vitest";
import { z } from "zod";

import { mockDefinitionOptions } from "@/areas/practices/admin/practice-editor/fixtures";

import { mockPracticeDefinitionOptions } from "./practice";

const citationRequirement = z.enum(["REQUIRED", "OPTIONAL", "FORBIDDEN"]);

const catalogs = globSync(
	"../server/application/src/main/resources/contracts/source-use/*/catalog.json",
);
if (catalogs.length !== 1 || catalogs[0] === undefined) {
	throw new Error("Expected one source catalog");
}
const catalog = z
	.object({
		sources: z.array(
			z.object({
				kind: z.string(),
				displayName: z.string(),
				itemKinds: z.array(z.string()),
				supportsComplete: z.boolean(),
				citation: z.object({ side: citationRequirement, commit: citationRequirement }),
			}),
		),
	})
	.parse(JSON.parse(readFileSync(catalogs[0], "utf8")));

const nativeKinds = new Map([
	["change", ["github.pull_request", "gitlab.merge_request"]],
	["issue", ["github.issue", "gitlab.work_item"]],
	["review", ["github.pull_request_review"]],
	["conversation", ["chat.thread"]],
	["document", ["docs.document"]],
]);

const needsOf = (supportsComplete: boolean | undefined) =>
	supportsComplete === true ? ["REQUIRED", "COMPLETE", "OPTIONAL"] : ["REQUIRED", "OPTIONAL"];

describe("practice definition options fixture", () => {
	it("matches the source catalog for every offered read source", () => {
		for (const itemType of [
			...mockPracticeDefinitionOptions.itemTypes,
			...mockDefinitionOptions.itemTypes,
		]) {
			for (const option of itemType.readSources) {
				const source = catalog.sources.find((candidate) => candidate.kind === option.source);
				expect(source, option.source).toBeDefined();
				const kinds = nativeKinds.get(itemType.kind);
				if (!kinds) throw new Error(`Missing native kinds for ${itemType.kind}`);
				expect(source?.itemKinds, option.source).toEqual(expect.arrayContaining(kinds));
				expect(option, option.source).toStrictEqual({
					source: source?.kind,
					label: source?.displayName,
					needs: needsOf(source?.supportsComplete),
					citation: source?.citation,
				});
			}
		}
	});
});
