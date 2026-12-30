import { expect, it } from "vitest";
import { documentOption } from "./fixtures";
import { reviewTargets } from "./review-targets";

it.each(["past", "schedule"] as const)("names only eligible tools in one %s choice", (mode) => {
	const chapter = {
		...documentOption,
		provider: "QUILLROOM",
		name: { one: "chapter", many: "chapters" },
	};
	expect(reviewTargets([documentOption, chapter], mode)).toStrictEqual([
		{ value: documentOption.kind, label: "Documents and chapters" },
	]);
	expect(reviewTargets([documentOption, { ...chapter, events: [] }], mode)).toStrictEqual([
		{ value: documentOption.kind, label: "Documents" },
	]);
});
