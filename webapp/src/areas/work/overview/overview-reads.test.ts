import { assert, describe, expect, it } from "vitest";

import type { SourceActivityCount, SourceActivitySummary } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { activityPeople, storyWorld } from "@/stories/world/world-api";

import {
	countsOfSources,
	coverageOf,
	groupsOfSources,
	measuresOf,
	newcomersOf,
	overviewFromReads,
	codeMeasuresOf,
	yearsOf,
} from "./overview-reads";

const day = (date: string) => new Date(`${date}T00:00:00Z`);
const count = (
	provider: string,
	kind: string,
	date: string,
	value: number,
): SourceActivityCount => ({
	count: value,
	day: day(date),
	kind,
	origin: { provider, name: provider, sourceKey: provider },
});
const SUMMARY: SourceActivitySummary = {
	current: {
		from: day("2026-12-01"),
		to: day("2026-12-04"),
		counts: [
			count("GITHUB", "issue.closed", "2026-12-01", 2),
			count("GITHUB", "issue.closed", "2026-12-03", 5),
			count("GITLAB", "issue.closed", "2026-12-02", 4),
			count("SLACK", "message.posted", "2026-12-02", 9),
			count("SLACK", "unnamed", "2026-12-02", 1),
		],
	},
	previous: {
		from: day("2026-11-28"),
		to: day("2026-12-01"),
		counts: [
			count("GITHUB", "issue.closed", "2026-11-29", 3),
			count("OUTLINE", "document.updated", "2026-11-29", 6),
		],
	},
};
const label = (_provider: string, kind: string) =>
	({
		"issue.closed": "Issues closed",
		"message.posted": "Messages",
		"document.updated": "Documents updated",
	})[kind];

describe("coverageOf and newcomersOf", () => {
	const people = activityPeople(storyWorld());

	it("names the repositories whose history is not complete, and nothing when all are", () => {
		const missing = people.coverage.totalRepositories - people.coverage.completeRepositories;
		expect(coverageOf(people)?.incomplete).toMatchObject({
			count: missing,
			of: people.coverage.totalRepositories,
		});
		const complete = {
			...people,
			coverage: {
				totalRepositories: 3,
				completeRepositories: 3,
				since: new Date(people.from.getTime() - 1),
			},
		};
		expect(coverageOf(complete)).toBeUndefined();
	});

	it("lists only people the read marks as first contributors, newest first, never automation", () => {
		const rows = newcomersOf(people);
		const marked = new Set(people.highlights.firstContributors);
		const automation = new Set(people.automation.map(({ person }) => person.id));
		expect(rows.filter(({ person }) => !marked.has(person.id))).toStrictEqual([]);
		expect(rows.filter(({ person }) => automation.has(person.id))).toStrictEqual([]);
		expect(rows.map(({ at }) => at.getTime())).toStrictEqual(
			rows.map(({ at }) => at.getTime()).sort((a, b) => b - a),
		);
		expect(rows.every(({ first }) => first === undefined)).toBe(true);
	});
});

describe("measuresOf", () => {
	const measures = measuresOf(SUMMARY, label);

	it("keeps each tool's count apart and sets the previous period beside it", () => {
		expect(measures.map(({ key, total, previous }) => [key, total, previous])).toStrictEqual([
			["GITHUB:issue.closed", 7, 3],
			["GITLAB:issue.closed", 4, 0],
			["SLACK:message.posted", 9, 0],
			["OUTLINE:document.updated", 0, 6],
		]);
	});

	it("has a bucket for every day of the period, also a day with nothing", () => {
		expect(measures[0]?.buckets.map(({ count: n }) => n)).toStrictEqual([2, 0, 5]);
	});

	it("leaves out a count that its tool does not name", () => {
		expect(measures.some(({ kind }) => kind === "unnamed")).toBe(false);
	});
});

describe("overviewFromReads", () => {
	it("leaves out every block that no read fills", () => {
		const overview = overviewFromReads({
			period: { label: "Last 30 days", previous: "Previous 30 days" },
			summary: { current: { from: day("2026-12-01"), to: day("2026-12-04"), counts: [] } },
			activityLabel: label,
		});
		expect(overview).toStrictEqual({
			period: {
				label: "Last 30 days",
				previous: "Previous 30 days",
				span: { from: day("2026-12-01"), to: day("2026-12-04") },
			},
			coverage: undefined,
			newcomers: undefined,
			openWork: undefined,
			flows: undefined,
			measures: undefined,
			years: undefined,
		});
	});
});

const GITLAB_WORDS = new Map([
	["scm.pull_request", { label: "Merge requests", states: ["OPEN", "MERGED"] }],
	["scm.pull_request_review", { label: "Approvals", states: ["APPROVED"] }],
	["scm.issue", { label: "Issues", states: ["OPEN", "CLOSED"] }],
]);
const gitLabWords = (provider: string, kind: string) =>
	provider === "GITLAB" ? GITLAB_WORDS.get(kind) : undefined;

const GITHUB_REVIEWS = new Map([
	[
		"scm.pull_request_review",
		{ label: "Reviews", states: ["APPROVED", "CHANGES_REQUESTED", "COMMENTED", "PENDING"] },
	],
]);
const gitHubReviews = (_: string, kind: string) => GITHUB_REVIEWS.get(kind);

describe("codeMeasuresOf", () => {
	const people = {
		...activityPeople(storyWorld()),
		from: day("2026-12-01"),
		to: day("2026-12-04"),
		actionSeries: {
			weeks: [],
			days: [
				{
					start: day("2026-12-01"),
					actions: [
						{ kind: "PULL_REQUEST_OPENED" as const, count: 3 },
						{ kind: "PULL_REQUEST_MERGED" as const, count: 1 },
						{ kind: "REVIEW_APPROVED" as const, count: 4 },
						{ kind: "REVIEW_COMMENTED" as const, count: 6 },
					],
				},
				{
					start: day("2026-12-03"),
					actions: [
						{ kind: "PULL_REQUEST_OPENED" as const, count: 2 },
						{ kind: "ISSUE_CLOSED" as const, count: 7 },
						{ kind: "ISSUE_OPENED" as const, count: 9 },
					],
				},
			],
		},
	};
	it("starts with the requests merged, then the reviews and the issues closed, in the tool's words", () => {
		const measures = codeMeasuresOf([{ provider: "GITLAB", people }], gitLabWords);
		// GitLab has approvals: a review that only comments is none.
		expect(measures.map((measure) => [measure.label, measure.total])).toStrictEqual([
			["Merge requests merged", 1],
			["Merge requests opened", 5],
			["Approvals", 4],
			["Issues closed", 7],
		]);
		expect(measures[1]?.buckets.map((bucket) => bucket.count)).toStrictEqual([3, 0, 2]);
		expect(measures[0]?.query).toBeUndefined();
	});

	it("counts every decision that the tool has as a state of a review", () => {
		const measures = codeMeasuresOf([{ provider: "GITHUB", people }], gitHubReviews);
		expect(measures.map((measure) => [measure.label, measure.total])).toStrictEqual([
			["Reviews", 10],
		]);
	});

	it("adds the sources of one tool into one row", () => {
		const measures = codeMeasuresOf(
			[
				{ provider: "GITLAB", people },
				{ provider: "GITLAB", people },
			],
			gitLabWords,
		);
		expect(measures.map((measure) => [measure.key, measure.total])).toStrictEqual([
			["GITLAB:PULL_REQUEST_MERGED", 2],
			["GITLAB:PULL_REQUEST_OPENED", 10],
			["GITLAB:REVIEWS", 8],
			["GITLAB:ISSUE_CLOSED", 14],
		]);
	});

	it("has no row for a tool that does not name its work", () => {
		expect(codeMeasuresOf([{ provider: "GITHUB", people }], gitLabWords)).toStrictEqual([]);
	});
});

describe("yearsOf", () => {
	const years = yearsOf(SUMMARY, label);

	it("gives each tool its own calendar and adds the counts of a day within the tool", () => {
		expect(
			years.map(({ provider, days }) => [provider, days.map(({ count: n }) => n)]),
		).toStrictEqual([
			["GITHUB", [2, 5]],
			["GITLAB", [4]],
			["SLACK", [9]],
		]);
	});

	it("has no calendar for a tool whose only counts have no name", () => {
		const unnamed = {
			current: { ...SUMMARY.current, counts: [count("SLACK", "unnamed", "2026-12-02", 1)] },
		};
		expect(yearsOf(unnamed, label)).toStrictEqual([]);
	});
});

/** A count of one source of a tool that has two of them. */
const fromSource = (sourceKey: string, value: number): SourceActivityCount => ({
	...count("SLACK", "REPLIED", "2026-12-02", value),
	origin: { provider: "SLACK", name: "Slack", sourceKey },
});

describe("countsOfSources", () => {
	const answer: SourceActivitySummary = {
		current: {
			from: day("2026-12-01"),
			to: day("2026-12-04"),
			counts: [fromSource("slack:T1", 4), fromSource("slack:T2", 9)],
		},
		previous: {
			from: day("2026-11-28"),
			to: day("2026-12-01"),
			counts: [fromSource("slack:T1", 2), fromSource("slack:T2", 5)],
		},
	};

	it("keeps the counts of a source and drops those of another source of the same tool", () => {
		const kept = countsOfSources(answer, ["slack:T2"]);
		expect(kept?.current.counts.map((row) => row.count)).toStrictEqual([9]);
		expect(kept?.previous?.counts.map((row) => row.count)).toStrictEqual([5]);
		// The tool still has a row, with the counts of the source that stayed only.
		assert(kept);
		const [replies] = measuresOf(kept, (_, kind) => kind);
		expect(replies?.total).toBe(9);
		expect(replies?.previous).toBe(5);
	});

	it("keeps the days of the answer when no source of it remains", () => {
		const kept = countsOfSources(answer, []);
		expect(kept?.current).toStrictEqual({ ...answer.current, counts: [] });
		expect(kept?.previous?.counts).toStrictEqual([]);
	});

	it("has nothing for a read without an answer", () => {
		expect(countsOfSources(undefined, ["slack:T1"])).toBeUndefined();
	});
});

/** The answer of one organization of a tool that has three of them. */
const organization = (sourceKey: string) => ({
	source: exampleReference({ provider: "GITHUB", kind: "site", id: sourceKey, sourceKey }),
});

describe("groupsOfSources", () => {
	it("keeps the answers of the sources by key and drops another source of the same tool", () => {
		const kept = groupsOfSources(
			[organization("17"), organization("18"), organization("19")],
			["18", "19"],
		);
		expect(kept.map(({ source }) => source.id)).toStrictEqual(["18", "19"]);
	});

	it("has no answer of a source that the reader may not see, which has no key", () => {
		expect(groupsOfSources([{ source: { availability: "UNAVAILABLE" } }], ["17"])).toStrictEqual(
			[],
		);
	});
});
