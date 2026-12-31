import { describe, expect, it } from "vitest";

import type { WorkCountGroup } from "@/api/types.gen";
import { openPull } from "@/integrations/items/token-fixtures";

import { groupsOfCounts } from "./work-table";

const at = new Date("2026-12-30T09:00:00Z");
const latest = { id: "7", type: "github.pull_request", reference: openPull, at };

function groupsOf(by: "type" | "week", ...groups: WorkCountGroup[]) {
	const asked: string[] = [];
	const table = groupsOfCounts(
		{ groups },
		{
			by,
			listLink: (query) => {
				asked.push(query);
				return { type: "a", key: null, props: {} };
			},
		},
	);
	return { asked, table };
}

const person = (key: string, name: string, count: number): WorkCountGroup => ({
	by: { person: key },
	person: { key, name, account: openPull },
	query: `of=activity&person=${key}&type=github.pull_request`,
	count,
	weeks: [count],
	latest: [latest],
});

describe("groupsOfCounts", () => {
	it("keeps the order of the server, the words of the tool and the query of each group", () => {
		const { asked, table } = groupsOf(
			"type",
			{ by: { type: "gitlab.merge_request" }, query: "type=gitlab.merge_request", latest: [] },
			{ by: { type: "github.pull_request" }, query: "q=1", count: 3, at, latest: [latest] },
		);
		expect(
			table.map(({ name, tool, count, items }) => [name, tool, count?.count, items.length]),
		).toStrictEqual([
			// No number is not zero.
			["Merge requests", "GitLab", undefined, 0],
			["Pull requests", "GitHub", 3, 1],
		]);
		expect(new Set(asked)).toStrictEqual(new Set(["type=gitlab.merge_request", "q=1"]));
	});

	it("names a week by its Monday, and counts it as work of the one type of its query", () => {
		const { table } = groupsOf("week", {
			by: { week: "2026-12-21" },
			query: "from=2026-12-21&of=activity&to=2026-12-28&type=github.pull_request",
			count: 2,
			latest: [latest],
		});
		expect(table.map(({ name, count }) => [name, count?.label])).toStrictEqual([
			["Week of 21 December 2026", "Pull requests"],
		]);
	});

	it("names a status in the word of its type, and says when no tool has it", () => {
		const groups = ["draft", "waiting"].map((status) => ({
			by: { status },
			query: `status=${status}&type=github.pull_request`,
			latest: [],
		}));
		const words = new Map([["github.pull_request draft", "Draft"]]);
		const table = groupsOfCounts(
			{ groups },
			{
				by: "status",
				listLink: () => ({ type: "a", key: null, props: {} }),
				statusName: (type, status) => words.get(`${type} ${status}`),
			},
		);
		expect(table.map(({ name }) => name)).toStrictEqual(["Draft", "Unknown status"]);
	});

	it("keeps people in the order of the server, with their page and without a number", () => {
		const table = groupsOfCounts(
			{ groups: [person("member.7", "Ada Lovelace", 2), person("member.8", "Grace Hopper", 9)] },
			{
				by: "person",
				listLink: () => ({ type: "a", key: null, props: {} }),
				personLink: (key) => ({ type: "a", key, props: {} }),
			},
		);
		expect(
			table.map(({ name, nameLink, count, weeks }) => [name, nameLink?.key, count?.count, weeks]),
		).toStrictEqual([
			["Ada Lovelace", "member.7", undefined, undefined],
			["Grace Hopper", "member.8", undefined, undefined],
		]);
	});

	it("names a type that the web does not know by the noun of its work", () => {
		const { table } = groupsOf("type", {
			by: { type: "github.discussion" },
			query: "type=github.discussion",
			count: 2,
			latest: [latest],
		});
		expect(table[0]?.name).toBe(openPull.noun.many);
		expect(table[0]?.count).toBeUndefined();
	});
});
