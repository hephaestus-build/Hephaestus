import { describe, expect, it } from "vitest";

import type { VisibleReference } from "@/api/types.gen";

import type {
	WorkCountGroup,
	WorkCounts,
	WorkDurations,
	WorkItem as WorkReadItem,
	WorkItemPage,
} from "@/areas/work/work-reads";
import {
	attentionFromCounts,
	flowFromReads,
	openWorkFromLanes,
	placeRowsFromCounts,
	reviewingFromCounts,
	waitingForReviewFromCounts,
} from "./overview-work-reads";

const AS_OF = new Date("2026-12-30T16:20:00Z");
const PULL_REQUEST = { one: "pull request", many: "pull requests" };

const group = (
	by: WorkCountGroup["by"],
	count: number,
	query: string,
	rest: Partial<WorkCountGroup> = {},
): WorkCountGroup => ({ by, count: { count, query }, ...rest });
const counts = (groups: WorkCountGroup[], rest: Partial<WorkCounts> = {}): WorkCounts => {
	let all = 0;
	for (const entry of groups) {
		all += entry.count.count;
	}
	return { asOf: AS_OF, total: { count: all, query: "all" }, groups, ...rest };
};
const total = (count: number, query: string) => ({ ...counts([]), total: { count, query } });

const reference = (label: string | undefined, title: string | undefined): VisibleReference => ({
	availability: "AVAILABLE",
	id: "5521",
	kind: "scm.pull_request",
	nativeLabel: label,
	title,
	noun: PULL_REQUEST,
	origin: { provider: "GITHUB", name: "GitHub", sourceKey: "github" },
});
const item = (id: string, openedAt: string | undefined, title = `Change ${id}`): WorkReadItem => ({
	id,
	kind: "scm.pull_request",
	tool: "GITHUB",
	reference: reference(`#${id}`, title),
	labels: [],
	people: [],
	openedAt: openedAt === undefined ? undefined : new Date(openedAt),
});
const page = (content: WorkReadItem[]): WorkItemPage => ({ content });

const sections = (provider: string) =>
	({
		GITHUB: { requests: "Review requests", changes: "Changes requested", failed: "Failing checks" },
		GITLAB: {
			requests: "Review requests",
			changes: "Changes requested",
			failed: "Failed pipelines",
		},
	})[provider];

describe("attentionFromCounts", () => {
	const mine = "kind=scm.pull_request&person=me&role=author";

	it("gives one entry per section and tool, with the tool's title, the count's query and the earliest opening", () => {
		const oldest = new Date("2026-12-20T09:12:00Z");
		const attention = attentionFromCounts(
			{
				reviewRequests: counts([
					group({ tool: "GITHUB" }, 7, "tool=GITHUB&waits=review&waitsFor=me", { oldest }),
					group({ tool: "gitlab" }, 2, "tool=gitlab&waits=review&waitsFor=me"),
				]),
				changesRequested: counts([
					group({ tool: "GITHUB" }, 1, `${mine}&tool=GITHUB&waits=author`),
				]),
				failedChecks: counts([group({ tool: "gitlab" }, 3, `${mine}&tool=gitlab&waits=checks`)]),
			},
			sections,
		);
		expect(attention).toStrictEqual([
			{
				key: "requests-GITHUB",
				label: "Review requests",
				count: 7,
				oldest,
				provider: "GITHUB",
				kind: "scm.pull_request",
				query: "tool=GITHUB&waits=review&waitsFor=me",
			},
			{
				key: "requests-GITLAB",
				label: "Review requests",
				count: 2,
				oldest: undefined,
				provider: "GITLAB",
				kind: "scm.pull_request",
				query: "tool=gitlab&waits=review&waitsFor=me",
			},
			{
				key: "changes-GITHUB",
				label: "Changes requested",
				count: 1,
				oldest: undefined,
				provider: "GITHUB",
				kind: "scm.pull_request",
				query: `${mine}&tool=GITHUB&waits=author`,
			},
			{
				key: "failed-GITLAB",
				label: "Failed pipelines",
				count: 3,
				oldest: undefined,
				provider: "GITLAB",
				kind: "scm.pull_request",
				query: `${mine}&tool=gitlab&waits=checks`,
			},
		]);
	});

	it("has no entry when nothing waits", () => {
		const nothing = {
			reviewRequests: counts([]),
			changesRequested: counts([]),
			failedChecks: counts([]),
		};
		expect(attentionFromCounts(nothing, sections)).toStrictEqual([]);
	});

	it("leaves out a section that a tool counts as zero", () => {
		const attention = attentionFromCounts(
			{
				reviewRequests: counts([group({ tool: "GITHUB" }, 0, "waits=review")]),
				changesRequested: counts([group({ tool: "GITHUB" }, 2, "waits=author")]),
				failedChecks: counts([]),
			},
			sections,
		);
		expect(attention.map(({ key, count }) => [key, count])).toStrictEqual([["changes-GITHUB", 2]]);
	});
	it("has no entry for a tool that declares no review sections", () => {
		const attention = attentionFromCounts(
			{
				reviewRequests: counts([group({ tool: "OUTLINE" }, 4, "waits=review")]),
				changesRequested: counts([]),
				failedChecks: counts([]),
			},
			sections,
		);
		expect(attention).toStrictEqual([]);
	});
});

const title = (provider: string) =>
	({ GITHUB: "Pull requests", GITLAB: "Merge requests" })[provider];

describe("waitingForReviewFromCounts", () => {
	it("gives one lane per tool under the tool's word, with the count's query and the rows of its page", () => {
		const openedAt = "2026-12-20T09:12:00Z";
		const waiting = waitingForReviewFromCounts({
			counts: counts([
				group({ tool: "github" }, 14, "tool=github&waits=review"),
				group({ tool: "gitlab" }, 3, "tool=gitlab&waits=review"),
				// A tool that waits for nothing and a tool without a word for its requests have no lane.
				group({ tool: "bitbucket" }, 0, "tool=bitbucket&waits=review"),
				group({ tool: "outline" }, 2, "tool=outline&waits=review"),
			]),
			pages: { GITHUB: page([item("8396", openedAt, "Work reads like the tool")]) },
			title,
		});
		expect(waiting).toStrictEqual({
			axis: "Open for",
			query: "all",
			lanes: [
				{
					key: "GITHUB",
					label: "Pull requests",
					provider: "GITHUB",
					count: 14,
					query: "tool=github&waits=review",
					items: [
						{
							key: "8396",
							label: "#8396 Work reads like the tool",
							since: new Date(openedAt),
							reference: reference("#8396", "Work reads like the tool"),
						},
					],
				},
				{
					key: "GITLAB",
					label: "Merge requests",
					provider: "GITLAB",
					count: 3,
					query: "tool=gitlab&waits=review",
					items: [],
				},
			],
		});
	});

	it("is absent when no request waits for a review", () => {
		expect(waitingForReviewFromCounts({ counts: counts([]), pages: {}, title })).toBeUndefined();
	});
});

const lane = (key: string, count: number) => group({ lane: key }, count, `lane=${key}`);

describe("openWorkFromLanes", () => {
	const words = {
		key: "github-pull-requests",
		title: "Open pull requests",
		provider: "GITHUB",
		failedChecksLabel: "Checks failing",
		noneLabel: "No review requested",
	};

	it("orders the lanes by what a request waits for and names each in the page's words", () => {
		const openedAt = "2026-12-20T09:12:00Z";
		const open = openWorkFromLanes({
			...words,
			// The read gives the largest group first. The page keeps its own order.
			lanes: counts([
				lane("none", 6),
				lane("draft", 5),
				lane("failed", 4),
				lane("merge", 3),
				lane("changes", 2),
				lane("review", 1),
			]),
			pages: { review: page([item("8396", openedAt, "Work reads like the tool")]) },
		});
		expect(open.lanes.map(({ key, label, count }) => [key, label, count])).toStrictEqual([
			["review", "Review requested", 1],
			["changes", "Changes requested", 2],
			["merge", "Approved", 3],
			["failed", "Checks failing", 4],
			["draft", "Draft", 5],
			["none", "No review requested", 6],
		]);
		expect({ ...open, lanes: open.lanes.slice(0, 1) }).toStrictEqual({
			key: "github-pull-requests",
			title: "Open pull requests",
			provider: "GITHUB",
			axis: "Open for",
			query: "all",
			lanes: [
				{
					key: "review",
					label: "Review requested",
					count: 1,
					query: "lane=review",
					items: [
						{
							key: "8396",
							label: "#8396 Work reads like the tool",
							since: new Date(openedAt),
							reference: reference("#8396", "Work reads like the tool"),
						},
					],
				},
			],
		});
	});

	it("keeps the entry with no lane when nothing is open", () => {
		expect(openWorkFromLanes({ ...words, lanes: counts([]), pages: {} }).lanes).toStrictEqual([]);
		const empty = openWorkFromLanes({ ...words, lanes: counts([lane("draft", 0)]), pages: {} });
		expect(empty.lanes).toStrictEqual([]);
	});

	it("counts a lane by its group when the page holds fewer rows", () => {
		const rows = Array.from({ length: 50 }, (_, index) =>
			item(String(index + 1), `2026-11-${String((index % 28) + 1).padStart(2, "0")}T08:00:00Z`),
		);
		const open = openWorkFromLanes({
			...words,
			lanes: counts([lane("review", 72), lane("draft", 3)]),
			pages: { review: page(rows) },
		});
		expect(open.lanes.map(({ key, count, items }) => [key, count, items.length])).toStrictEqual([
			["review", 72, 50],
			["draft", 3, 0],
		]);
	});

	it("draws no dot for a row without its opening and names a row without a title by its noun", () => {
		const untitled = {
			...item("7", "2026-12-01T00:00:00Z"),
			reference: reference(undefined, undefined),
		};
		const open = openWorkFromLanes({
			...words,
			lanes: counts([lane("draft", 2)]),
			pages: { draft: page([item("6", undefined), untitled]) },
		});
		expect(
			open.lanes.map(({ count, items }) => [count, items.map(({ label }) => label)]),
		).toStrictEqual([[2, ["pull request"]]]);
	});
});

const durations = (
	measure: WorkDurations["measure"],
	n: number,
	median?: number,
	quartiles?: { lower: number; upper: number },
): WorkDurations => ({
	asOf: AS_OF,
	measure,
	groups: [{ by: {}, median, quartiles, n: { count: n, query: `measure=${measure}` } }],
});

const stage = (key: string, count: number, before: number): WorkCountGroup => ({
	by: { stage: key },
	count: {
		count,
		query: `stage=${key}`,
		before: { count: before, query: `stage=${key}&before` },
	},
});

describe("flowFromReads", () => {
	const words = {
		key: "github-pull-requests",
		title: "Pull requests",
		noun: PULL_REQUEST,
		provider: "GITHUB",
		kind: "scm.pull_request",
	};
	const stages = counts([
		stage("opened", 18, 20),
		stage("review", 22, 19),
		stage("merged", 15, 11),
	]);

	it("turns the seconds of each duration into milliseconds and keeps each step's own number", () => {
		const flow = flowFromReads({
			...words,
			firstReview: durations("first-review", 64, 18_000, { lower: 3600, upper: 90_000 }),
			firstReviewBefore: durations("first-review", 50, 21_600),
			merge: durations("merge", 15, 86_400, { lower: 7200, upper: 259_200 }),
			mergeBefore: durations("merge", 11, 172_800),
			stages,
			weeks: counts(
				[
					group({ week: "2026-12-28" }, 2, "w3"),
					group({ week: "2026-12-14" }, 9, "w1"),
					group({ week: "2026-12-07" }, 4, "w0"),
				],
				// A Monday to a Thursday: four weeks, and none merged in the week of 21 December.
				{ from: "2026-12-07", to: "2026-12-31" },
			),
		});
		expect(flow).toStrictEqual({
			...words,
			merged: { count: 15, before: 11, query: "stage=merged" },
			total: { q1: 7_200_000, median: 86_400_000, q3: 259_200_000, before: 172_800_000 },
			steps: [
				{
					key: "first-review",
					label: "Time to first review",
					count: 64,
					typical: { q1: 3_600_000, median: 18_000_000, q3: 90_000_000, before: 21_600_000 },
					query: "measure=first-review",
				},
			],
			weeks: [4, 9, 0, 2],
			stages: [
				{ key: "opened", label: "Opened", count: 18, before: 20, query: "stage=opened" },
				{ key: "review", label: "In review", count: 22, before: 19, query: "stage=review" },
				{ key: "merged", label: "Merged", count: 15, before: 11, query: "stage=merged" },
			],
		});
	});

	it("has no flow when the read counts no merged stage", () => {
		const nothing: WorkDurations = { asOf: AS_OF, measure: "merge", groups: [] };
		expect(
			flowFromReads({ ...words, firstReview: nothing, merge: nothing, stages: counts([]) }),
		).toBeUndefined();
	});

	it("gives no typical time below five durations, and no earlier median below five", () => {
		const quartiles = { lower: 600, upper: 6000 };
		const flow = flowFromReads({
			...words,
			firstReview: durations("first-review", 4, 1800, quartiles),
			firstReviewBefore: durations("first-review", 30, 3600),
			merge: durations("merge", 5, 7200, quartiles),
			mergeBefore: durations("merge", 4, 9000),
			stages,
		});
		expect(flow?.steps.map(({ count, typical }) => [count, typical])).toStrictEqual([
			[4, undefined],
		]);
		expect(flow?.total).toStrictEqual({
			q1: 600_000,
			median: 7_200_000,
			q3: 6_000_000,
			before: undefined,
		});
		expect(flow?.weeks).toBeUndefined();
	});

	it("keeps the step with a count of zero when nothing took it", () => {
		const flow = flowFromReads({
			...words,
			firstReview: { asOf: AS_OF, measure: "first-review", groups: [] },
			merge: durations("merge", 0),
			stages,
		});
		expect(flow?.steps).toStrictEqual([
			{
				key: "first-review",
				label: "Time to first review",
				count: 0,
				typical: undefined,
				query: undefined,
			},
		]);
		expect(flow?.total).toBeUndefined();
	});
});

const reviewers = (...shares: number[]) =>
	counts(shares.map((share, index) => group({ person: `member.${index}` }, share, "by-person")));

describe("reviewingFromCounts", () => {
	const words = { key: "github", provider: "GITHUB", noun: PULL_REQUEST };
	const merged = total(41, "stage=merged");
	const byPeople = total(33, "measure=first-review&stage=merged");

	it("counts the merged requests, those a person reviewed, and how few reviewers did half", () => {
		expect(
			reviewingFromCounts({
				...words,
				merged,
				byPeople,
				reviewers: reviewers(9, 8, 6, 4, 3, 1, 1),
			}),
		).toStrictEqual({
			...words,
			merged: {
				count: 41,
				query: "stage=merged",
				byPeople: { count: 33, query: "measure=first-review&stage=merged" },
			},
			// 9 + 8 = 17 of 32 is the first sum that holds half.
			distribution: { reviewers: 7, halfBy: 2 },
		});
	});

	it("has no entry when nothing merged and nobody reviewed", () => {
		const none = total(0, "stage=merged");
		expect(
			reviewingFromCounts({ ...words, merged: none, byPeople: none, reviewers: counts([]) }),
		).toBeUndefined();
	});

	it("has no distribution when nobody reviewed what merged", () => {
		const reviewing = reviewingFromCounts({
			...words,
			merged,
			byPeople: total(0, "none"),
			reviewers: reviewers(0),
		});
		expect(reviewing?.distribution).toBeUndefined();
		expect(reviewing?.merged.byPeople.count).toBe(0);
	});

	it.each([
		["one reviewer who did most of it", [2, 30, 2, 1], { reviewers: 4, halfBy: 1 }],
		["equal reviewers", [5, 5, 5, 5], { reviewers: 4, halfBy: 2 }],
		["three equal reviewers, where one and a half is two", [3, 3, 3], { reviewers: 3, halfBy: 2 }],
		["one reviewer", [4], { reviewers: 1, halfBy: 1 }],
	])("finds the fewest reviewers with half of it for %s", (_name, shares, distribution) => {
		expect(
			reviewingFromCounts({ ...words, merged, byPeople, reviewers: reviewers(...shares) })
				?.distribution,
		).toStrictEqual(distribution);
	});

	it("says no number of reviewers for an answer as long as the read's limit", () => {
		const cut = reviewers(...Array.from({ length: 500 }, () => 1));
		expect(
			reviewingFromCounts({ ...words, merged, byPeople, reviewers: cut })?.distribution,
		).toBeUndefined();
	});
});

describe("placeRowsFromCounts", () => {
	const app = "github.repository.41";
	const docs = "github.repository.42";
	const quiet = "github.repository.43";
	const latest = new Date("2026-12-30T15:02:11Z");
	// Three weeks: a Wednesday in the first one to a Wednesday in the running one.
	const period = { from: "2026-12-09", to: "2026-12-24" };

	it("joins the four answers by place, with a zero for a week without a group", () => {
		const rows = placeRowsFromCounts({
			weeks: counts(
				[
					group({ place: app, week: "2026-12-21" }, 5, "w"),
					group({ place: app, week: "2026-12-07" }, 3, "w"),
					group({ place: docs, week: "2026-12-14" }, 1, "w"),
					// A week outside the period of the answer has no column.
					group({ place: docs, week: "2026-11-30" }, 8, "w"),
				],
				period,
			),
			open: counts([group({ place: app }, 12, "o"), group({ place: quiet }, 1, "o")]),
			reviewRequested: counts([group({ place: app }, 4, "r")]),
			latest: counts([group({ place: app }, 40, "l", { latest }), group({ place: docs }, 2, "l")]),
		});
		expect([...rows]).toStrictEqual([
			[app, { weeks: [3, 0, 5], open: 12, reviewRequested: 4, lastActivityAt: latest }],
			[docs, { weeks: [0, 1, 0], open: 0, reviewRequested: 0, lastActivityAt: undefined }],
			[quiet, { weeks: [0, 0, 0], open: 1, reviewRequested: 0 }],
		]);
	});

	it("has no row when no answer names a place", () => {
		const nothing = counts([], period);
		const rows = placeRowsFromCounts({
			weeks: nothing,
			open: nothing,
			reviewRequested: nothing,
			latest: nothing,
		});
		expect(rows.size).toBe(0);
	});

	it("has no column for the week that starts on the first day after the period", () => {
		const rows = placeRowsFromCounts({
			weeks: counts([group({ place: app, week: "2026-12-14" }, 2, "w")], {
				from: "2026-12-07",
				// A Monday. The period ends on the Sunday before it.
				to: "2026-12-21",
			}),
			open: counts([]),
			reviewRequested: counts([]),
			latest: counts([]),
		});
		expect(rows.get(app)?.weeks).toStrictEqual([0, 2]);
	});
});
