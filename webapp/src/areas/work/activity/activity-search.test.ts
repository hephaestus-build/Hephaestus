import { expect, it } from "vitest";

import {
	arrivalOf,
	openCategory,
	SELF_WORK_LEVEL_KINDS,
	workStack,
	WORKSPACE_WORK_LEVEL_KINDS,
} from "./activity-search";

const keys = (levels: { kind: string; id: string }[]) =>
	levels.map(({ kind, id }) => `${kind}:${id}`);

it("keeps the person's category behind the item and stops at that item", () => {
	const detail = ["person:ada", "activity:reviews", "item:9007199254740993", "item:456"];
	const levels = workStack(detail, WORKSPACE_WORK_LEVEL_KINDS);
	expect(keys(levels)).toStrictEqual(detail.slice(0, 3));
	expect(openCategory(levels)).toBe("reviews");
});

it("opens an item directly from the reader's timeline, and a part only over its item", () => {
	expect(keys(workStack(["item:123"], SELF_WORK_LEVEL_KINDS))).toStrictEqual(["item:123"]);
	expect(
		keys(workStack(["item:123", "part:file:src/a.ts:12"], SELF_WORK_LEVEL_KINDS)),
	).toStrictEqual(["item:123", "part:file:src/a.ts:12"]);
	expect(workStack(["part:file:src/a.ts:12"], SELF_WORK_LEVEL_KINDS)).toStrictEqual([]);
});

it("opens no person on the reader's own tab", () => {
	expect(keys(workStack(["person:ada", "item:123"], SELF_WORK_LEVEL_KINDS))).toStrictEqual([
		"item:123",
	]);
});

it("opens a category alone on the reader's own tab, and only over its person beside people", () => {
	expect(keys(workStack(["activity:reviews"], SELF_WORK_LEVEL_KINDS))).toStrictEqual([
		"activity:reviews",
	]);
	expect(workStack(["activity:reviews"], WORKSPACE_WORK_LEVEL_KINDS)).toStrictEqual([]);
	expect(
		keys(workStack(["activity:reviews", "activity:issues"], SELF_WORK_LEVEL_KINDS)),
	).toStrictEqual(["activity:reviews"]);
	expect(workStack(["activity:bogus"], SELF_WORK_LEVEL_KINDS)).toStrictEqual([]);
});

it.each(["", "work:123", "0", "12345678901234567890"])(
	"drops a malformed item ID %s and keeps the level behind it",
	(id) => {
		expect(
			keys(workStack(["activity:reviews", `item:${id}`], SELF_WORK_LEVEL_KINDS)),
		).toStrictEqual(["activity:reviews"]);
	},
);

it("reads what a link points at inside the work, and nothing from a value that names none", () => {
	expect(arrivalOf("COMMENT:rev:12")).toStrictEqual({ part: "COMMENT", id: "rev:12" });
	expect(arrivalOf(undefined)).toBeUndefined();
	expect(arrivalOf("COMMENT")).toBeUndefined();
	expect(arrivalOf("COMMENT: ")).toBeUndefined();
	expect(arrivalOf("FILE:src/a.ts")).toBeUndefined();
});

it("opens the work of a query first or over a person, an item over it, and no category over it", () => {
	const list = "list:type=github.pull_request&status=open";
	expect(keys(workStack([list, "item:12"], SELF_WORK_LEVEL_KINDS))).toStrictEqual([
		list,
		"item:12",
	]);
	expect(
		keys(workStack(["person:ada", list, "item:12"], WORKSPACE_WORK_LEVEL_KINDS)),
	).toStrictEqual(["person:ada", list, "item:12"]);
	expect(keys(workStack([list, "activity:reviews"], SELF_WORK_LEVEL_KINDS))).toStrictEqual([list]);
});
