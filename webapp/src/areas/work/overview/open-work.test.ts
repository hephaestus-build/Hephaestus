import { describe, expect, it } from "vitest";

import { openWorkOf, openWorkQuery } from "./open-work";

const TYPE = {
	key: "gitlab.merge_request",
	label: "Merge requests",
	provider: "GITLAB",
	kind: "scm.pull_request",
	// The tool's order and the tool's words.
	statuses: [
		{ code: "review", label: "Review requested", open: true },
		{ code: "failed", label: "Pipeline failed", open: true },
		{ code: "draft", label: "Draft", open: true },
		{ code: "merged", label: "Merged", open: false },
	],
};
const group = (status: string, count: number | undefined, oldest?: string) => ({
	by: { status },
	count,
	oldest: oldest === undefined ? undefined : new Date(oldest),
	latest: [],
	query: `status=${status}&type=gitlab.merge_request`,
});

describe("openWorkQuery", () => {
	it("asks for every open status of the type, by status", () => {
		expect(openWorkQuery(TYPE)).toStrictEqual({
			type: ["gitlab.merge_request"],
			status: ["review", "failed", "draft"],
			by: ["status"],
		});
	});

	it("does not ask for a status that the count does not take", () => {
		expect(
			openWorkQuery({
				key: "gitlab.merge_request",
				statuses: [
					{ code: "review", label: "Review requested", open: true },
					{ code: "blocked", label: "Blocked", open: true },
				],
			})?.status,
		).toStrictEqual(["review"]);
	});

	it("has no question for a type without an open status", () => {
		expect(
			openWorkQuery({
				key: "outline.document",
				statuses: [{ code: "merged", label: "Merged", open: false }],
			}),
		).toBeUndefined();
		expect(openWorkQuery({ key: "slack.thread", statuses: [] })).toBeUndefined();
	});
});

describe("openWorkOf", () => {
	it("takes the total and its query from the server and never adds the lanes up", () => {
		const open = openWorkOf(TYPE, {
			total: { count: 40, query: "all" },
			groups: [group("review", 3, "2026-12-01T08:00:00Z"), group("draft", 5)],
		});

		expect(open).toMatchObject({ total: 40, query: "all", title: "Merge requests" });
	});

	it("puts the lanes in the tool's order with the tool's words, whatever order the server counts them in", () => {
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
				query: "status=review&type=gitlab.merge_request",
			},
			{
				key: "failed",
				label: "Pipeline failed",
				count: 1,
				oldest: undefined,
				query: "status=failed&type=gitlab.merge_request",
			},
			{
				key: "draft",
				label: "Draft",
				count: 5,
				oldest: undefined,
				query: "status=draft&type=gitlab.merge_request",
			},
		]);
	});

	it("has no lane for a status without a number, and none for a status that is not open", () => {
		const open = openWorkOf(TYPE, {
			total: { count: 2, query: "all" },
			groups: [group("review", undefined), group("merged", 7), group("draft", 2)],
		});

		expect(open?.lanes.map(({ key }) => key)).toStrictEqual(["draft"]);
	});

	it("has no entry, and no zero, for a type without a total", () => {
		expect(openWorkOf(TYPE, { total: undefined, groups: [group("review", 3)] })).toBeUndefined();
	});
});
