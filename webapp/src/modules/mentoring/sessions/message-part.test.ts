import { expect, it } from "vitest";

import { partName, partHash } from "./message-part";

it.each([
	["file:src/app/route.test.ts:NEW:3", "route.test.ts:3", "file:src/app/route.test.ts:NEW:3"],
	["file:docs/C#.md", "C#.md", "file:docs/C%23.md"],
	[
		"passage:What the directions do",
		"What the directions do",
		"passage:What%20the%20directions%20do",
	],
	["comment:PRRT_1", "Comment", "at:COMMENT:PRRT_1"],
	["check:0f9c", "Check", "feedback"],
])("names and opens %s", (part, name, hash) => {
	expect(partName(part)).toBe(name);
	expect(partHash(part)).toBe(hash);
});
