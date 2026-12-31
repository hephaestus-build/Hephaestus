import { describe, expect, it } from "vitest";

import { yearDaysQuery, yearOf, yearTypesOf, yearWeeksQuery } from "./year-calendars";

const ISSUES = {
	key: "github.issue",
	label: "Issues",
	provider: "GITHUB",
	noun: { one: "issue", many: "issues" },
};
const REQUESTS = {
	key: "github.pull_request",
	label: "Pull requests",
	provider: "GITHUB",
	noun: { one: "pull request", many: "pull requests" },
};
const DAYS = { from: "2026-12-07", to: "2026-12-21" };
const group = (by: Record<string, string>, count?: number, weeks?: number[]) => ({
	by,
	count,
	weeks,
	latest: [],
	query: "",
});

describe("the questions of the calendars", () => {
	it("ask once for the weeks of all types, and once for the days of each", () => {
		const scope = { days: DAYS, own: false };
		expect(yearWeeksQuery(["github.issue", "github.pull_request"], scope)).toStrictEqual({
			of: "activity",
			person: undefined,
			from: "2026-12-07",
			to: "2026-12-21",
			type: ["github.issue", "github.pull_request"],
			by: ["type"],
		});
		expect(yearDaysQuery("github.issue", scope)).toStrictEqual({
			of: "activity",
			person: undefined,
			from: "2026-12-07",
			to: "2026-12-21",
			type: ["github.issue"],
			by: ["day"],
		});
	});

	it("ask for what the reader did on the reader's own page", () => {
		const own = { days: DAYS, own: true };
		expect(yearWeeksQuery(["github.issue"], own).person).toStrictEqual(["me"]);
		expect(yearDaysQuery("github.issue", own).person).toStrictEqual(["me"]);
	});
});

describe("yearTypesOf", () => {
	it("keeps the order of the types, and leaves out a type with no work and one without a number", () => {
		const groups = [
			group({ type: "slack.thread" }),
			group({ type: "github.pull_request" }, 9, [4, 6]),
			group({ type: "outline.document" }, 0, [0, 0]),
			group({ type: "github.issue" }, 5, [3, 2]),
		];
		const types = [
			ISSUES,
			REQUESTS,
			{ ...ISSUES, key: "slack.thread" },
			{ ...ISSUES, key: "outline.document" },
			{ ...ISSUES, key: "figma.board" },
		];

		expect(yearTypesOf(types, { groups })).toStrictEqual([
			{ type: ISSUES, weeks: [3, 2] },
			{ type: REQUESTS, weeks: [4, 6] },
		]);
	});
});

describe("yearOf", () => {
	const answer = {
		from: new Date("2026-12-07T00:00:00Z"),
		to: new Date("2026-12-21T00:00:00Z"),
		groups: [group({ day: "2026-12-08" }, 3), group({ day: "2026-12-09" }, 2)],
	};

	it("has the server's days and the server's weeks, and never adds days up to a week", () => {
		// The same issue was active on both days: the week has three pieces of work, not five.
		expect(yearOf({ type: ISSUES, weeks: [3, 0] }, answer)).toStrictEqual({
			key: "github.issue",
			title: "Issues",
			provider: "GITHUB",
			noun: { one: "issue", many: "issues" },
			span: { from: answer.from, to: answer.to },
			weeks: [3, 0],
			days: [
				{ day: new Date("2026-12-08T00:00:00Z"), count: 3 },
				{ day: new Date("2026-12-09T00:00:00Z"), count: 2 },
			],
		});
	});

	it("leaves out a day without a number", () => {
		const groups = [group({ day: "2026-12-08" }), group({ day: "2026-12-09" }, 2)];
		expect(yearOf({ type: ISSUES, weeks: [2, 0] }, { ...answer, groups })?.days).toStrictEqual([
			{ day: new Date("2026-12-09T00:00:00Z"), count: 2 },
		]);
	});
});
