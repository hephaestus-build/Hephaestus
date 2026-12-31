import { describe, expect, it } from "vitest";

import { openWorkOf, openWorkQuery } from "./open-work";

const TYPE = { key: "github.pull_request", label: "Pull requests", provider: "GITHUB" };
const group = (status: string, count: number | undefined, oldest?: string) => ({
	by: { status },
	count,
	oldest: oldest === undefined ? undefined : new Date(oldest),
	latest: [],
	query: `status=${status}&type=github.pull_request`,
});

describe("openWorkQuery", () => {
	it("asks for every open status of one type, by status", () => {
		expect(openWorkQuery("github.pull_request")).toStrictEqual({
			type: ["github.pull_request"],
			status: ["review", "open", "changes", "merge", "failed", "draft"],
			by: ["status"],
		});
	});
});

describe("openWorkOf", () => {
	it("takes the total and its query from the server and never adds the lanes up", () => {
		const open = openWorkOf(TYPE, {
			total: { count: 40, query: "all" },
			groups: [group("review", 3, "2026-12-01T08:00:00Z"), group("draft", 5)],
		});

		expect(open).toMatchObject({ total: 40, query: "all", title: "Pull requests" });
	});

	it("puts the lanes in the fixed order, whatever order the server counts them in", () => {
		const open = openWorkOf(TYPE, {
			total: { count: 9, query: "all" },
			groups: [group("draft", 5), group("failed", 1), group("review", 3, "2026-12-01T08:00:00Z")],
		});

		expect(
			open?.lanes.map(({ key, label, count, oldest, query }) => ({
				key,
				label,
				count,
				oldest,
				query,
			})),
		).toStrictEqual([
			{
				key: "review",
				label: "Review requested",
				count: 3,
				oldest: new Date("2026-12-01T08:00:00Z"),
				query: "status=review&type=github.pull_request",
			},
			{
				key: "failed",
				label: "Checks failing",
				count: 1,
				oldest: undefined,
				query: "status=failed&type=github.pull_request",
			},
			{
				key: "draft",
				label: "Draft",
				count: 5,
				oldest: undefined,
				query: "status=draft&type=github.pull_request",
			},
		]);
	});

	it("has no lane for a status without a number, and none for a status that is not open", () => {
		const open = openWorkOf(TYPE, {
			total: { count: 2, query: "all" },
			groups: [group("review", undefined), group("merged", 7), group("open", 2)],
		});

		expect(open?.lanes.map(({ key }) => key)).toStrictEqual(["open"]);
	});

	it("has no entry, and no zero, for a type without a total", () => {
		expect(openWorkOf(TYPE, { total: undefined, groups: [group("review", 3)] })).toBeUndefined();
	});
});
