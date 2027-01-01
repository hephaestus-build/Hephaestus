import { describe, expect, it } from "vitest";

import type { Tool, WorkOverview, WorkOverviewCount } from "@/api/types.gen";

import { gapsOf, measuresOf, overviewFromReads } from "./overview-reads";

const day = (date: string) => new Date(`${date}T00:00:00Z`);

const type = (key: string, kind: string, one: string) => ({
	key,
	kind,
	name: { one, many: `${one}s` },
	part: { one: "file", many: "files" },
	group: "code",
	events: [],
	onWork: [],
	peopleRoles: [],
	roles: [],
	statuses: [],
});
const word = (measure: string, itemKinds: string[], one: string, many: string, code = measure) => ({
	code,
	measure,
	itemKinds,
	did: "did",
	counted: { one, many },
});
const REQUEST = "gitlab.merge_request";
const ISSUE = "gitlab.work_item";
const GITLAB = {
	key: "GITLAB",
	name: "GitLab",
	placeKinds: [],
	types: [
		type("gitlab.merge_request", REQUEST, "merge request"),
		type("gitlab.issue", ISSUE, "issue"),
	],
	activities: [
		word("PULL_REQUEST_MERGED", [REQUEST], "merged merge request", "merged merge requests"),
		word(
			"REVIEWED",
			[REQUEST],
			"reviewed merge request",
			"reviewed merge requests",
			"REVIEW_APPROVED",
		),
		word(
			"REVIEWED",
			[REQUEST],
			"reviewed merge request",
			"reviewed merge requests",
			"REVIEW_COMMENTED",
		),
		word("COMMENTED", [REQUEST], "merge request with comments", "merge requests with comments"),
		word("COMMENTED", [ISSUE], "issue with comments", "issues with comments"),
	],
} satisfies Tool;

const counted = (
	of: string,
	activity: string,
	total: number,
	before?: number,
): WorkOverviewCount => ({
	key: `${of}.${activity.toLowerCase()}`,
	type: of,
	activity,
	total,
	before,
	bucket: "DAY",
	buckets: [
		{ start: day("2026-12-01"), count: total },
		{ start: day("2026-12-02"), count: 0 },
	],
	query: `event=${activity}&of=activity&type=${of}`,
});
const missing = (
	of: string,
	activity: string,
	reason: WorkOverviewCount["missing"],
): WorkOverviewCount => ({
	key: `${of}.${activity.toLowerCase()}`,
	type: of,
	activity,
	missing: reason,
	bucket: "DAY",
	query: "",
});
const ofGitLab = (...counts: WorkOverviewCount[]): WorkOverview["tools"][number] => ({
	tool: "GITLAB",
	complete: true,
	counts,
	open: [],
});

describe("measuresOf", () => {
	it("has each count of the server in the server's order, in the tool's words", () => {
		const measures = measuresOf(
			ofGitLab(
				counted("gitlab.merge_request", "PULL_REQUEST_MERGED", 4, 6),
				counted("gitlab.merge_request", "REVIEWED", 0, 0),
			),
			GITLAB,
		);
		expect(measures).toStrictEqual([
			{
				key: "gitlab.merge_request.pull_request_merged",
				provider: "GITLAB",
				kind: REQUEST,
				noun: { one: "merged merge request", many: "merged merge requests" },
				label: "Merged merge requests",
				total: 4,
				previous: 6,
				bucket: "DAY",
				buckets: [
					{ start: Date.UTC(2026, 11, 1), count: 4 },
					{ start: Date.UTC(2026, 11, 2), count: 0 },
				],
				query: "event=PULL_REQUEST_MERGED&of=activity&type=gitlab.merge_request",
			},
			expect.objectContaining({ label: "Reviewed merge requests", total: 0, previous: 0 }),
		]);
	});

	it("keeps a count without an earlier number apart from one that was zero", () => {
		const measures = measuresOf(
			ofGitLab(
				counted("gitlab.merge_request", "PULL_REQUEST_MERGED", 4),
				counted("gitlab.merge_request", "REVIEWED", 4, 0),
			),
			GITLAB,
		);
		expect(measures.map(({ previous }) => previous)).toStrictEqual([undefined, 0]);
	});

	it("takes the word of the type where one activity counts two types", () => {
		const measures = measuresOf(
			ofGitLab(
				counted("gitlab.merge_request", "COMMENTED", 5),
				counted("gitlab.issue", "COMMENTED", 2),
				counted("gitlab.merge_request", "REVIEWED", 3),
			),
			GITLAB,
		);
		expect(measures.map(({ label }) => label)).toStrictEqual([
			"Merge requests with comments",
			"Issues with comments",
			"Reviewed merge requests",
		]);
	});

	it("leaves out a count that its tool does not name, and one without a number", () => {
		const counts = ofGitLab(
			counted("gitlab.merge_request", "RENAMED", 5),
			counted("gitlab.epic", "COMMENTED", 5),
			missing("gitlab.issue", "COMMENTED", "NO_ACCESS"),
		);
		expect(measuresOf(counts, GITLAB)).toStrictEqual([]);
		expect(measuresOf(counts, undefined)).toStrictEqual([]);
	});
});

describe("gapsOf", () => {
	it("keeps the reasons apart, each with its types once", () => {
		const counts = ofGitLab(
			missing("gitlab.merge_request", "PULL_REQUEST_MERGED", "NO_ACCESS"),
			missing("gitlab.merge_request", "REVIEWED", "NO_ACCESS"),
			missing("gitlab.issue", "COMMENTED", "INCOMPLETE"),
			counted("gitlab.merge_request", "COMMENTED", 0),
		);
		expect(gapsOf(counts, GITLAB)).toStrictEqual([
			{ provider: "GITLAB", reason: "NO_ACCESS", types: ["merge requests"] },
			{ provider: "GITLAB", reason: "INCOMPLETE", types: ["issues"] },
		]);
	});
});

describe("overviewFromReads", () => {
	const period = { label: "Last 30 days", previous: "Previous 30 days" };
	const none = {
		openWork: undefined,
		flows: undefined,
		reviewing: undefined,
		measures: undefined,
		gaps: undefined,
		incompleteHistory: undefined,
		years: undefined,
	};

	it("leaves out every block that no read fills", () => {
		expect(overviewFromReads({ period, tools: [GITLAB], openWork: [] })).toStrictEqual({
			period: { ...period, span: undefined },
			...none,
		});
	});

	it("takes the days of the period from the server", () => {
		const counts: WorkOverview = {
			asOf: day("2026-12-03"),
			from: day("2026-12-01"),
			to: day("2026-12-03"),
			tools: [],
			query: "",
			items: { content: [] },
		};
		expect(overviewFromReads({ period, tools: [GITLAB], counts })).toStrictEqual({
			period: { ...period, span: { from: day("2026-12-01"), to: day("2026-12-03") } },
			...none,
		});
	});

	it("names a tool with an incomplete history only when the server says that it is", () => {
		const counts: WorkOverview = {
			asOf: day("2026-12-03"),
			from: day("2026-12-01"),
			to: day("2026-12-03"),
			tools: [
				{ ...ofGitLab(), historyComplete: false },
				{ ...ofGitLab(), tool: "GITHUB", historyComplete: true },
				{ ...ofGitLab(), tool: "SLACK" },
			],
			query: "",
			items: { content: [] },
		};
		expect(overviewFromReads({ period, tools: [GITLAB], counts }).incompleteHistory).toStrictEqual([
			"GITLAB",
		]);
	});

	it("leaves the first import of a tool to its own notice, and names the other tool with an incomplete history", () => {
		const counts: WorkOverview = {
			asOf: day("2026-12-03"),
			from: day("2026-12-01"),
			to: day("2026-12-03"),
			tools: [
				{ ...ofGitLab(), historyComplete: false },
				{ ...ofGitLab(), tool: "GITHUB", historyComplete: false },
			],
			query: "",
			items: { content: [] },
		};
		// GitHub only runs one more update, which `updatedAt` tells from a first import.
		const updated = { ...GITLAB, key: "GITHUB", importing: true, updatedAt: day("2026-12-02") };
		const tools: Tool[] = [{ ...GITLAB, importing: true }, updated];
		expect(overviewFromReads({ period, tools, counts }).incompleteHistory).toStrictEqual([
			"GITHUB",
		]);
	});
});
