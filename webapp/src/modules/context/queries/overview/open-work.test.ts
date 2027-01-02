import { describe, expect, it } from "vitest";

import { openWorkOf, openWorkOfTypes, openWorkQuery } from "./open-work";

const TYPE = {
	key: "gitlab.merge_request",
	label: "Merge requests",
	noun: { one: "merge request", many: "merge requests" },
	provider: "GITLAB",
	kind: "gitlab.merge_request",
	// The tool's order and the tool's words.
	statuses: [
		{ code: "review", label: "Review requested", open: true },
		{ code: "failed", label: "Pipeline failed", open: true },
		{ code: "draft", label: "Draft", open: true },
		{ code: "merged", label: "Merged", open: false },
	],
};
const held = (status: string, count: number, oldest?: string) => ({
	status,
	count,
	oldest: oldest === undefined ? undefined : new Date(oldest),
	query: `status=${status}&type=gitlab.merge_request`,
});

describe("openWorkQuery", () => {
	it("names every open status of the type", () => {
		expect(openWorkQuery(TYPE)).toStrictEqual({
			type: ["gitlab.merge_request"],
			status: ["review", "failed", "draft"],
		});
	});

	it("leaves out a status that the list does not take", () => {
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

	it("has no list for a type without an open status", () => {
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
	it("takes the total from the server, never adds the lanes up, and lists every open status", () => {
		const open = openWorkOf(TYPE, {
			total: 40,
			statuses: [held("review", 3, "2026-12-01T08:00:00Z"), held("draft", 5)],
		});

		expect(open).toMatchObject({
			total: 40,
			query: "type=gitlab.merge_request&status=review&status=failed&status=draft",
			title: "Merge requests",
		});
	});

	it("puts the lanes in the tool's order with the tool's words, whatever order the server counts them in", () => {
		const open = openWorkOf(TYPE, {
			total: 9,
			statuses: [held("draft", 5), held("failed", 1), held("review", 3, "2026-12-01T08:00:00Z")],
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

	it("has no lane for a status that the server leaves out, and none for a status that is not open", () => {
		const open = openWorkOf(TYPE, {
			total: 2,
			statuses: [held("merged", 7), held("draft", 2)],
		});

		expect(open?.lanes.map(({ key }) => key)).toStrictEqual(["draft"]);
	});

	it("has no entry, and no zero, for a type without a total", () => {
		expect(openWorkOf(TYPE, { total: undefined, statuses: [held("review", 3)] })).toBeUndefined();
	});
});

describe("openWorkOfTypes", () => {
	it("finds each type in the answer for its tool, and leaves out a type that the answer does not name", () => {
		const day = new Date("2026-12-31T00:00:00Z");
		const counts = {
			asOf: day,
			from: day,
			to: day,
			tools: [
				{
					tool: "GITLAB" as const,
					complete: true,
					counts: [],
					open: [
						{ type: "gitlab.work_item", total: 8, statuses: [] },
						{ type: TYPE.key, total: 3, statuses: [held("review", 3)] },
					],
				},
			],
			query: "",
			items: { content: [] },
		};
		const types = [{ ...TYPE, key: "github.pull_request" }, TYPE];
		expect(openWorkOfTypes(types, counts).map(({ key, total }) => [key, total])).toStrictEqual([
			[TYPE.key, 3],
		]);
		expect(openWorkOfTypes(types, undefined)).toStrictEqual([]);
	});
});
