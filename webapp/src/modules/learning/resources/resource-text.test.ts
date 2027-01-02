import { describe, expect, it } from "vitest";

import { type EditableText, textProblems } from "@/modules/learning/entry/entry-text";
import { firstText } from "@/modules/learning/entry/what-helps";
import { practiceText, resourceText } from "./resource-text";

const guide = { ...firstText("GUIDE", "How to stack changes"), summary: "Small steps." };
const kind = resourceText({
	placeOf: () => null,
	addressOf: () => "",
	placeLink: () => {
		throw new Error("No test renders the link");
	},
});
const problems = (rest: Partial<EditableText>, of = kind) =>
	textProblems({ ...guide, ...rest }, of).map(({ field, inDraft = false }) => ({ field, inDraft }));

describe("resourceText", () => {
	it("needs the words of the chosen source, and nothing of the others", () => {
		expect(problems({ source: "PAGE" })).toStrictEqual([{ field: "page", inDraft: false }]);
		expect(problems({ source: "WEB" })).toStrictEqual([{ field: "webAddress", inDraft: false }]);
		expect(problems({ source: "ITEM" })).toStrictEqual([{ field: "place", inDraft: false }]);
		expect(problems({ source: "ITEM", placeHidden: true })).toStrictEqual([]);
		expect(problems({ source: "PAGE", page: "First, split it." })).toStrictEqual([]);
		expect(
			problems({ source: "ITEM", place: { itemId: "4", partType: null, partKey: null } }),
		).toStrictEqual([]);
	});

	it.each(["http://example.com", "example.com", "https://ada@example.com", "https://a b.com"])(
		"keeps the address %s out of a draft too",
		(webAddress) => {
			expect(problems({ source: "WEB", webAddress })).toStrictEqual([
				{ field: "webAddress", inDraft: true },
			]);
		},
	);

	it.each(["https://example.com", "https://example.com/a?b=c#d"])("takes %s", (webAddress) => {
		expect(problems({ source: "WEB", webAddress })).toStrictEqual([]);
	});
});

it("needs a page for a practice", () => {
	expect(problems({}, practiceText)).toStrictEqual([{ field: "page", inDraft: false }]);
});
