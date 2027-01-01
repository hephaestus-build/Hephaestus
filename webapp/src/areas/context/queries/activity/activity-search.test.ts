import { expect, it } from "vitest";

import { arrivalOf, workStack } from "./activity-search";

const keys = (detail: string[]) => workStack(detail).map(({ kind, id }) => `${kind}:${id}`);

const LIST = "list:type=github.pull_request&status=open";

it("opens an item over the work of a query, and stops at that item", () => {
	const detail = [LIST, "item:9007199254740993", "item:456"];
	expect(keys(detail)).toStrictEqual(detail.slice(0, 2));
});

it("opens an item directly from the page, and a part only over its item", () => {
	expect(keys(["item:123"])).toStrictEqual(["item:123"]);
	expect(keys(["item:123", "part:file:src/a.ts:12"])).toStrictEqual([
		"item:123",
		"part:file:src/a.ts:12",
	]);
	expect(keys(["part:file:src/a.ts:12"])).toStrictEqual([]);
});

it.each(["person:ada", "activity:reviews"])(
	"opens nothing for a level that Work no longer has (%s)",
	(level) => {
		expect(keys([level])).toStrictEqual([]);
		expect(keys([LIST, level])).toStrictEqual([LIST]);
	},
);

it.each(["", "work:123", "0", "12345678901234567890"])(
	"drops a malformed item ID %s and keeps the level behind it",
	(id) => {
		expect(keys([LIST, `item:${id}`])).toStrictEqual([LIST]);
	},
);

it("reads what a link points at inside the work, and nothing from a value that names none", () => {
	expect(arrivalOf("COMMENT:rev:12")).toStrictEqual({ part: "COMMENT", id: "rev:12" });
	expect(arrivalOf(undefined)).toBeUndefined();
	expect(arrivalOf("COMMENT")).toBeUndefined();
	expect(arrivalOf("COMMENT: ")).toBeUndefined();
	expect(arrivalOf("FILE:src/a.ts")).toBeUndefined();
});
