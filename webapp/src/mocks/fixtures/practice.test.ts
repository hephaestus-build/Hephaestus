import { describe, expect, it } from "vitest";

import { mockDefinitionOptions } from "@/areas/practices/admin/practice-editor/fixtures";

import { mockPracticeDefinitionOptions } from "./practice";

describe("practice definition options fixture", () => {
	it("uses the same rules for each source in both practice editors", () => {
		const sources = mockPracticeDefinitionOptions.itemTypes.flatMap((item) => item.readSources);
		expect(sources.length).toBeGreaterThan(0);
		for (const item of mockDefinitionOptions.itemTypes) {
			for (const option of item.readSources) {
				expect(
					sources.find((source) => source.source === option.source),
					option.source,
				).toStrictEqual(option);
			}
		}
	});
});
