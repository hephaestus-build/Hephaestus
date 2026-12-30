import { assert, describe, expect, it } from "vitest";

import { NOTHING_OPEN, ONLY_WAITING, OPEN_WORK } from "@/stories/activity-story-data";

import { openWorkIsCut, openWorkTableState } from "./open-work-table";
import type { WorkTableGroup } from "./work-table";

function rowsOf(group: WorkTableGroup | undefined) {
	assert(group?.rows.status === "ready");
	return group.rows.page.content;
}

function ready(...openWork: (typeof OPEN_WORK)[]) {
	const state = openWorkTableState({ status: "ready", openWork });
	assert(state.status === "ready");
	return state;
}

describe("openWorkTableState", () => {
	it("puts what waits for the reader first, each row with the reason in the words of its tool", () => {
		const { pinned } = ready(OPEN_WORK);
		expect(pinned?.name).toBe("Needs your attention");
		expect(rowsOf(pinned).map((row) => row.reason)).toStrictEqual([
			"Review requested",
			"Review requested",
			"Checks failing",
			"Changes requested",
		]);
	});

	it("groups the rest of the open work by type in the words of its tool", () => {
		const { pinned, groups } = ready(OPEN_WORK);
		expect(groups.map((group) => [group.name, rowsOf(group).length])).toStrictEqual([
			["Pull requests", 8],
			["Issues", 2],
		]);
		const waiting = new Set(rowsOf(pinned).map((row) => row.reference.id));
		expect(
			groups.flatMap((group) => rowsOf(group)).filter((row) => waiting.has(row.reference.id)),
		).toStrictEqual([]);
	});

	it("counts an item once when two connections of the read hold it", () => {
		const once = ready(ONLY_WAITING).groups.map((group) => rowsOf(group).length);
		expect(once).not.toStrictEqual([]);
		expect(
			ready(ONLY_WAITING, ONLY_WAITING).groups.map((group) => rowsOf(group).length),
		).toStrictEqual(once);
	});

	it("has no first group when nothing waits for the reader", () => {
		const state = ready(ONLY_WAITING);
		expect(state.pinned).toBeUndefined();
		expect(state.groups.map((group) => group.name)).toStrictEqual(["Pull requests"]);
	});

	it("keeps a read that is not ready as it is", () => {
		expect(openWorkTableState({ status: "loading" })).toStrictEqual({ status: "loading" });
	});
});

describe("openWorkIsCut", () => {
	it("says when a list of the read is cut", () => {
		expect(openWorkIsCut([NOTHING_OPEN])).toBe(false);
		expect(
			openWorkIsCut([NOTHING_OPEN, { ...NOTHING_OPEN, issues: { content: [], hasMore: true } }]),
		).toBe(true);
	});
});
