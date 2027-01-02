import { expect, it } from "vitest";
import { documentOption } from "./review-settings-fixtures";
import { reviewTargets } from "./review-targets";

it("names only eligible tools in one choice", () => {
	const chapter = {
		...documentOption,
		provider: "QUILLROOM",
		name: { one: "chapter", many: "chapters" },
	};
	expect(reviewTargets([documentOption, chapter])).toStrictEqual([
		{ value: documentOption.kind, label: "Documents and chapters" },
	]);
	expect(reviewTargets([documentOption, { ...chapter, events: [] }])).toStrictEqual([
		{ value: documentOption.kind, label: "Documents" },
	]);
});
