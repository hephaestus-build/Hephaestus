import { describe, expect, it } from "vitest";

import { yearQuery, yearsOf } from "./year-calendars";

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
const FROM = new Date("2026-12-07T00:00:00Z");
const TO = new Date("2026-12-21T00:00:00Z");
/** Two weeks of days, with work on the second and the third. */
const daysOf = (second: number, third: number) =>
	Array.from(
		{ length: 14 },
		(_, index) =>
			new Map([
				[1, second],
				[2, third],
			]).get(index) ?? 0,
	);
const group = (type: string, count?: number, weeks?: number[], days?: number[]) => ({
	by: { type },
	count,
	weeks,
	days,
	latest: [],
	query: "",
});

describe("yearQuery", () => {
	it("asks once for the weeks and the days of all types of the tools", () => {
		expect(yearQuery(["github", "slack"], { days: DAYS, own: false })).toStrictEqual({
			of: "activity",
			person: undefined,
			from: "2026-12-07",
			to: "2026-12-21",
			tool: ["github", "slack"],
			by: ["type"],
		});
	});

	it("asks for what the reader did on the reader's own page", () => {
		expect(yearQuery(["github"], { days: DAYS, own: true }).person).toStrictEqual(["me"]);
	});
});

describe("yearsOf", () => {
	it("has the server's days and the server's weeks, and never adds days up to a week", () => {
		// The same issue was active on both days: the week has three pieces of work, not five.
		const groups = [group("github.issue", 3, [3, 0], daysOf(3, 2))];
		expect(yearsOf([ISSUES], { from: FROM, to: TO, groups })).toStrictEqual([
			{
				key: "github.issue",
				title: "Issues",
				provider: "GITHUB",
				noun: { one: "issue", many: "issues" },
				span: { from: FROM, to: TO },
				weeks: [3, 0],
				days: [
					{ day: new Date("2026-12-08T00:00:00Z"), count: 3 },
					{ day: new Date("2026-12-09T00:00:00Z"), count: 2 },
				],
			},
		]);
	});

	it("keeps the order of the types, and leaves out a type with no work and one without a number", () => {
		const groups = [
			group("slack.thread"),
			group("github.pull_request", 9, [4, 6], daysOf(4, 1)),
			group("outline.document", 0, [0, 0], daysOf(0, 0)),
			group("github.issue", 5, [3, 2], daysOf(3, 0)),
		];
		const types = [
			ISSUES,
			REQUESTS,
			{ ...ISSUES, key: "slack.thread" },
			{ ...ISSUES, key: "outline.document" },
			{ ...ISSUES, key: "figma.board" },
		];
		expect(yearsOf(types, { from: FROM, to: TO, groups }).map(({ key }) => key)).toStrictEqual([
			"github.issue",
			"github.pull_request",
		]);
	});
});
