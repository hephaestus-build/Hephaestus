import { describe, expect, it } from "vitest";

import type { SourceActivityCount, SourceActivitySummary } from "@/api/types.gen";
import {
	GITLAB_OPEN_WORK,
	MANY_REVIEW_REQUESTS,
	NOTHING_OPEN,
	ONLY_WAITING,
	OPEN_WORK,
} from "@/stories/activity-story-data";
import { activityPeople, storyWorld } from "@/stories/world/world-api";

import { groupOpenWork } from "@/areas/work/activity/open-work-groups";
import {
	attentionOf,
	coverageOf,
	measuresOf,
	newcomersOf,
	overviewFromReads,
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

const sections = (provider: string) =>
	({
		GITHUB: { requests: "Review requests", changes: "Changes requested", failed: "Failing checks" },
		GITLAB: {
			requests: "Review requests",
			changes: "Changes requested",
			failed: "Failed pipelines",
		},
	})[provider];

describe("attentionOf", () => {
	it("counts what the page's own grouping says needs the reader", () => {
		const groups = groupOpenWork(OPEN_WORK);
		const attention = attentionOf(OPEN_WORK, sections);
		expect(attention.map(({ key, count: n }) => [key, n])).toStrictEqual([
			["requests-GITHUB", groups["review-requested"].length],
			["changes-GITHUB", 1],
			["failed-GITHUB", 1],
			["team-requests-GITHUB", OPEN_WORK.teamReviewRequests.content.length],
		]);
		expect(attention.map(({ team }) => team)).toStrictEqual([
			undefined,
			undefined,
			undefined,
			true,
		]);
		expect(groups["review-requested"].length).toBeLessThan(OPEN_WORK.reviewRequests.content.length);
	});

	it("has no entry when nothing asks anything of the reader", () => {
		expect(attentionOf(NOTHING_OPEN, sections)).toStrictEqual([]);
		expect(attentionOf(ONLY_WAITING, sections)).toStrictEqual([]);
	});

	it("says that there are more when the read gave only its first page", () => {
		expect(attentionOf(MANY_REVIEW_REQUESTS, sections)).toMatchObject([
			{ key: "requests-GITHUB", count: 8, more: true },
		]);
	});

	it("gives each tool the title of its own section", () => {
		expect(attentionOf(GITLAB_OPEN_WORK, sections).map(({ label: text }) => text)).toContain(
			"Failed pipelines",
		);
		expect(attentionOf(GITLAB_OPEN_WORK, sections).map(({ label: text }) => text)).not.toContain(
			"Failing checks",
		);
	});
});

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
			reviewSections: sections,
		});
		expect(overview).toStrictEqual({
			period: {
				label: "Last 30 days",
				previous: "Previous 30 days",
				span: { from: day("2026-12-01"), to: day("2026-12-04") },
			},
			coverage: undefined,
			attention: undefined,
			newcomers: undefined,
			measures: undefined,
			years: undefined,
		});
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

	it("keeps the reader's section, with nothing in it, when their open work is empty", () => {
		const overview = overviewFromReads({
			period: { label: "Last 30 days", previous: "Previous 30 days" },
			openWork: NOTHING_OPEN,
			summary: { current: { from: day("2026-12-01"), to: day("2026-12-04"), counts: [] } },
			activityLabel: label,
			reviewSections: sections,
		});
		expect(overview.attention).toStrictEqual([]);
	});
});
