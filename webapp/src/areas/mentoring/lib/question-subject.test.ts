import { expect, it } from "vitest";

import {
	chooseSubject,
	openSubject,
	partHash,
	partName,
	subjectAt,
	subjectOf,
} from "./question-subject";

const subject = (itemId: string) => ({ about: subjectAt(itemId), label: `#${itemId}` });

it("asks about the newest open level, and about a chosen part before it", () => {
	const closePage = openSubject("acme", subject("18"));
	const closeLevel = openSubject("acme", subject("19"));
	expect(subjectOf("acme")?.label).toBe("#19");
	expect(subjectOf("globex")).toBeUndefined();

	chooseSubject("acme", subject("20"));
	expect(subjectOf("acme")?.label).toBe("#20");
	chooseSubject("acme", undefined);
	closeLevel();
	expect(subjectOf("acme")?.label).toBe("#18");
	closePage();
	expect(subjectOf("acme")).toBeUndefined();

	// Other work that opens ends a choice that was never sent.
	chooseSubject("acme", subject("20"));
	openSubject("acme", subject("21"))();
	expect(subjectOf("acme")).toBeUndefined();
});

it("names only the item where the address of the part is too long for the server", () => {
	expect(subjectAt("18", { part: `file:${"a".repeat(600)}`, revision: null })).toStrictEqual({
		itemId: "18",
		part: undefined,
		revision: undefined,
	});
});

it.each([
	["file:src/app/route.test.ts:NEW:3", "route.test.ts:3", "file:src/app/route.test.ts:NEW:3"],
	["file:docs/C#.md", "C#.md", "file:docs/C%23.md"],
	[
		"passage:What the directions do",
		"What the directions do",
		"passage:What%20the%20directions%20do",
	],
	["comment:PRRT_1", "Comment", "at:COMMENT:PRRT_1"],
	["result:0f9c", "Observation", "feedback"],
])("names and opens %s", (part, name, hash) => {
	expect(partName(part)).toBe(name);
	expect(partHash(part)).toBe(hash);
});
