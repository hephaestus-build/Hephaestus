import { describe, expect, it } from "vitest";

import { changedBeside } from "./catalog-entry";
import { catalogEntryByKey } from "./catalog-examples";

const { content } = catalogEntryByKey("limiting-work");
const nameOf = (key: string) => `Name of ${key}`;

describe("changedBeside", () => {
	it("names nothing when only the text differs", () => {
		const other = { ...content, text: { ...content.text, summary: "Another one." } };
		expect(changedBeside(content, other, nameOf)).toStrictEqual([]);
	});

	it("says another order of what helps, and a mark that one side does not have", () => {
		const other = {
			...content,
			helpedBy: ["one-logical-change", "make-parts-that-work-alone"],
			icon: null,
		};
		expect(changedBeside(content, other, nameOf)).toStrictEqual([
			{
				label: "What helps",
				ours: "Name of make-parts-that-work-alone\nName of one-logical-change",
				offered: "Name of one-logical-change\nName of make-parts-that-work-alone",
			},
			{ label: "Icon", ours: "Layers", offered: null },
		]);
	});
});
