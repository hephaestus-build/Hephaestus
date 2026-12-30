import { millisecondsInDay, millisecondsInHour } from "date-fns/constants";
import {
	CircleDashedIcon,
	CircleXIcon,
	EyeIcon,
	GitMergeIcon,
	GitPullRequestArrowIcon,
	GitPullRequestDraftIcon,
	GitPullRequestIcon,
	MessageSquareDiffIcon,
} from "lucide-react";

import type { UserInfo } from "@/api/types.gen";
import type {
	OverviewItem,
	OverviewLane,
	OverviewMeasure,
	OverviewPlace,
	WorkOverviewData,
} from "@/areas/work/overview/work-overview";
import type { CalendarDay } from "@/components/patterns/metrics/ActivityCalendar";
import type { Milestone } from "@/components/patterns/metrics/MilestoneTimeline";

import { ada, bob, chen, dana, eli, elodie, fay, gus } from "./activity-story-data";
import { exampleReference } from "./integrations/test-data";
import { daysBefore, hoursBefore, minutesBefore, STORY_NOW } from "./story-clock";

// The shapes follow counts taken from real places: a research group with several tools, and an
// open source repository where automation opens, reviews and merges most changes. The names,
// titles and people are invented.

const HOUR = millisecondsInHour;
const DAY = millisecondsInDay;
const ICON = "size-4 shrink-0 text-muted-foreground";

/** A repeatable sequence in [0, 1), so a story draws the same picture on every run. */
function sequence(seed: number): () => number {
	let state = (seed * 7919 + 104_729) % 2_147_483_647;
	return () => {
		state = (state * 48_271) % 2_147_483_647;
		return state / 2_147_483_647;
	};
}

const utcDay = (time: number) => {
	const day = new Date(time);
	return Date.UTC(day.getUTCFullYear(), day.getUTCMonth(), day.getUTCDate());
};
const TODAY = utcDay(STORY_NOW);

function person(id: number, login: string, name: string): UserInfo {
	return {
		id,
		login,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "person",
			id: String(id),
			title: name,
			nativeLabel: login,
			url: `https://github.com/${login}`,
		}),
	};
}
export const hana = person(21, "hana", "Hana Kobayashi");
export const ivo = person(22, "ivo", "Ivo Marković");
export const jun = person(23, "jun", "Jun Park");
export const kemi = person(24, "kemi", "Oluwakemi Adeyemi-Thornton");

const repository = (id: string, path: string) =>
	exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id,
		nativeLabel: path,
		path,
		url: `https://github.com/${path}`,
	});
const HEPHAESTUS = repository("10", "hephaestus-build/Hephaestus");
const ARTEMIS = repository("11", "hephaestus-build/Artemis");
const ATHENA = repository("12", "ls1intum/Athena");
const THESES = repository("13", "ls1intum/thesis-management");
const PIPELINES = exampleReference({
	provider: "GITLAB",
	kind: "scm.repository",
	id: "40",
	nativeLabel: "aet/platform/pipelines",
	path: "aet/platform/pipelines",
	url: "https://gitlab.example.org/aet/platform/pipelines",
});
const INFRASTRUCTURE = exampleReference({
	provider: "GITLAB",
	kind: "scm.repository",
	id: "41",
	nativeLabel: "aet/platform/infrastructure-as-code-for-the-teaching-cluster",
	path: "aet/platform/infrastructure-as-code-for-the-teaching-cluster",
	url: "https://gitlab.example.org/aet/platform/infrastructure",
});
const CHANNEL_DEV = exampleReference({
	provider: "SLACK",
	kind: "chat.channel",
	id: "C1",
	nativeLabel: "#hephaestus-dev",
	title: "hephaestus-dev",
});
const CHANNEL_THESES = exampleReference({
	provider: "SLACK",
	kind: "chat.channel",
	id: "C2",
	nativeLabel: "#thesis-reviews",
	title: "thesis-reviews",
});
const HANDBOOK = exampleReference({
	provider: "OUTLINE",
	kind: "docs.collection",
	id: "col1",
	title: "Engineering handbook",
});

let nextId = 3000;
function change(
	number: number,
	title: string,
	at = HEPHAESTUS,
	state: "OPEN" | "MERGED" = "OPEN",
	draft = false,
): OverviewItem {
	const gitlab = at.origin.provider === "GITLAB";
	nextId += 1;
	return {
		id: `${gitlab ? "gitlab" : "github"}-${nextId}`,
		reference: exampleReference({
			provider: at.origin.provider,
			kind: "scm.pull_request",
			id: String(nextId),
			nativeLabel: `${gitlab ? "!" : "#"}${number}`,
			title,
			place: at,
			url: `${at.url ?? ""}/pull/${number}`,
			state: { code: state, name: state === "OPEN" ? "Open" : "Merged" },
			traits: draft ? [{ code: "DRAFT", name: "Draft" }] : [],
		}),
	};
}
const thread = (id: string, title: string): OverviewItem => ({
	id: `slack-${id}`,
	reference: exampleReference({
		provider: "SLACK",
		kind: "chat.thread",
		id,
		title,
		place: CHANNEL_DEV,
	}),
});
const document = (id: string, title: string): OverviewItem => ({
	id: `outline-${id}`,
	reference: exampleReference({
		provider: "OUTLINE",
		kind: "docs.document",
		id,
		title,
		place: HANDBOOK,
	}),
});

const TITLES = [
	"Show open work on the Activity page",
	"Cache team paths between renders",
	"Keep the earliest approval after a force push",
	"Charge retries through one queue",
	"Read merge request approvals from the reviewer list",
	"Stop the sync when the token is revoked",
	"Document the backup restore drill",
	"Name each practice in the review summary",
	"Split the feedback card into reason and next step",
	"Follow renamed repositories during backfill",
	"Reject a webhook that repeats a delivery",
	"Count a re-requested review once",
	"Let a mentor answer link to the cited line",
	"Move the retention job to the scheduler",
	"Hide a contributor from the public page",
	"Group release candidates under their release",
	"Use the workspace time zone for weekly digests",
	"Explain a withheld result in the review trace",
	"Resume a Slack backfill after a rate limit",
	"Keep a draft when the session expires",
];

function lane(
	key: string,
	label: string,
	icon: OverviewLane["icon"],
	ages: readonly number[],
	offset: number,
	draft = false,
): OverviewLane {
	return {
		key,
		label,
		icon,
		query: `lane=${key}`,
		items: ages.map((hours, index) => {
			const title = TITLES[(offset + index) % TITLES.length] ?? "Untitled";
			const gitlab = index % 4 === 3;
			const number = 2300 + offset * 7 + index;
			const item = change(number, title, gitlab ? PIPELINES : HEPHAESTUS, "OPEN", draft);
			return {
				key: item.id,
				label: `${gitlab ? "!" : "#"}${number} ${title}`,
				since: new Date(STORY_NOW - hours * HOUR),
			};
		}),
	};
}

function daily(seed: number, days: number, level: number, weekend = 0.25) {
	const next = sequence(seed);
	return Array.from({ length: days }, (_, index) => {
		const start = TODAY - (days - 1 - index) * DAY;
		const weekday = new Date(start).getUTCDay();
		const factor = weekday === 0 || weekday === 6 ? weekend : 1;
		return { start, count: Math.round(next() * level * 2 * factor) };
	});
}

function measure(
	key: string,
	provider: string,
	kind: string,
	label: string,
	seed: number,
	level: number,
	previous: number,
): OverviewMeasure {
	const buckets = daily(seed, 30, level);
	return {
		key,
		provider,
		kind,
		label,
		total: buckets.reduce((sum, { count }) => sum + count, 0),
		previous,
		bucket: "DAY",
		buckets,
		query: `measure=${key}`,
	};
}

function weeks(seed: number, level: number, trend = 0): number[] {
	const next = sequence(seed);
	return Array.from({ length: 12 }, (_, index) =>
		Math.max(0, Math.round(next() * level * 2 * (1 + (trend * (index - 6)) / 6))),
	);
}

function place(
	key: string,
	reference: OverviewPlace["reference"],
	depth: number,
	values: readonly number[],
	details: Partial<OverviewPlace> = {},
): OverviewPlace {
	return {
		key,
		reference,
		depth,
		weeks: values,
		waiting: 0,
		peopleCount: 0,
		people: [],
		...details,
	};
}
const group = (key: string, provider: string, kind: string, title: string): OverviewPlace =>
	place(key, exampleReference({ provider, kind, id: key, title, nativeLabel: title }), 0, []);

/** How much of a normal week happens in each month: a quiet August, and half terms in March and September. */
const TERM: Record<number, number> = { 2: 0.6, 7: 0.2, 8: 0.6 };

/** A year of days with the rhythm of a university: terms, a quiet August, and weeks before a release. */
function yearOfDays(seed: number, level: number): CalendarDay[] {
	const next = sequence(seed);
	return Array.from({ length: 365 }, (_, index) => {
		const start = TODAY - (364 - index) * DAY;
		const day = new Date(start);
		const weekday = day.getUTCDay();
		const month = day.getUTCMonth();
		const term = TERM[month] ?? 1;
		const holiday = month === 11 && day.getUTCDate() > 22 ? 0.15 : 1;
		const weekend = weekday === 0 || weekday === 6 ? 0.12 : 1;
		const sprint = index % 42 > 35 ? 1.9 : 1;
		const count = Math.round(next() * next() * level * 3 * term * holiday * weekend * sprint);
		return { day: new Date(start), count };
	}).filter(({ count }) => count > 0);
}

const RELEASE_DAYS = [
	["v0.88.0", 171, false],
	["v0.89.0", 148, false],
	["v0.90.0", 121, false],
	["v0.91.0", 80, false],
	["v0.92.0", 79, false],
	["v0.93.0", 76, false],
	["v0.94.1", 74, false],
	["v0.95.0", 61, false],
	["v1.0.0-rc.1", 59, true],
	["v1.0.0-rc.5", 53, true],
	["v1.0.0-rc.9", 44, true],
	["v1.0.0-rc.12", 39, true],
	["v1.0.0-rc.16", 35, true],
	["v1.0.0-rc.20", 34, true],
	["v1.0.0-rc.24", 32, true],
	["v1.0.0-rc.28", 28, true],
	["v1.0.0-rc.29", 26, true],
	["v1.0.0-rc.31", 11, true],
] as const;
const RELEASE_CHANGES = [
	212, 187, 240, 96, 31, 58, 44, 133, 61, 74, 88, 52, 67, 23, 41, 39, 18, 207,
];
const RELEASES: Milestone[] = RELEASE_DAYS.map(([label, days, minor], index) => ({
	key: label,
	label,
	at: daysBefore(days),
	minor,
	detail: `${RELEASE_CHANGES[index] ?? 0} changes`,
}));

const period = {
	label: "the last 30 days",
	previous: "the 30 days before",
	span: { from: new Date(TODAY - 29 * DAY), to: new Date(TODAY + DAY) },
};

/**
 * A research group: two GitHub organizations, a GitLab group with a subgroup, Slack and Outline,
 * fourteen people. The numbers of a place where people open and review the changes.
 */
export const RESEARCH_GROUP: WorkOverviewData = {
	period,
	since: {
		label: "Since Friday, 18 December",
		facts: [
			{
				key: "for-you",
				count: 3,
				noun: { one: "review asked of you", many: "reviews asked of you" },
				provider: "GITHUB",
				kind: "scm.pull_request_review",
				query: "lane=review&who=me",
				forReader: true,
			},
			{
				key: "merged",
				count: 41,
				noun: { one: "pull request merged", many: "pull requests merged" },
				provider: "GITHUB",
				kind: "scm.pull_request",
				query: "since&merged&tool=github",
			},
			{
				key: "mr-merged",
				count: 12,
				noun: { one: "merge request merged", many: "merge requests merged" },
				provider: "GITLAB",
				kind: "scm.pull_request",
				query: "since&merged&tool=gitlab",
			},
			{
				key: "threads",
				count: 17,
				noun: { one: "thread", many: "threads" },
				provider: "SLACK",
				kind: "chat.thread",
				query: "since&tool=slack",
			},
			{
				key: "documents",
				count: 6,
				noun: { one: "document revised", many: "documents revised" },
				provider: "OUTLINE",
				kind: "docs.document",
				query: "since&tool=outline",
			},
			{
				key: "releases",
				count: 2,
				noun: { one: "release", many: "releases" },
				provider: "GITHUB",
				kind: "scm.release",
				query: "since&releases",
			},
		],
	},
	now: [
		{
			person: ada,
			verb: "reviewed",
			item: change(2331, "Keep the earliest approval after a force push"),
			at: minutesBefore(9),
		},
		{
			person: chen,
			verb: "opened",
			item: change(418, "Read merge request approvals from the reviewer list", PIPELINES),
			at: minutesBefore(34),
		},
		{
			person: dana,
			verb: "replied in",
			item: thread("t1", "Does the retention job need a lock?"),
			at: hoursBefore(1),
		},
		{
			person: kemi,
			verb: "pushed to",
			item: change(2327, "Explain a withheld result in the review trace", HEPHAESTUS, "OPEN", true),
			at: hoursBefore(2),
		},
		{
			person: elodie,
			verb: "revised",
			item: document("d1", "How we review: what a reviewer checks first"),
			at: hoursBefore(5),
		},
		{
			person: gus,
			verb: "merged",
			item: change(2319, "Move the retention job to the scheduler", HEPHAESTUS, "MERGED"),
			at: hoursBefore(7),
		},
		{
			person: bob,
			verb: "opened",
			item: change(2334, "Follow renamed repositories during backfill"),
			at: hoursBefore(20),
		},
	],
	waiting: {
		axis: "Open for",
		lanes: [
			lane(
				"review",
				"Review",
				<EyeIcon aria-hidden className={ICON} />,
				[2, 3, 5, 9, 21, 22, 26, 49, 70, 122, 216, 820],
				0,
			),
			lane(
				"changes",
				"Changes by the author",
				<MessageSquareDiffIcon aria-hidden className={ICON} />,
				[18, 30, 52, 140, 290],
				3,
			),
			lane(
				"approved",
				"Approved, not merged",
				<GitMergeIcon aria-hidden className={ICON} />,
				[1, 3, 7, 44],
				6,
			),
			lane(
				"checks",
				"Checks failing",
				<CircleXIcon aria-hidden className={ICON} />,
				[4, 28, 75],
				9,
			),
			lane(
				"draft",
				"Draft",
				<GitPullRequestDraftIcon aria-hidden className={ICON} />,
				[6, 20, 51, 170, 400, 1100, 1900],
				12,
				true,
			),
		],
	},
	flows: [
		{
			key: "github-pull-requests",
			title: "Pull requests",
			noun: { one: "pull request", many: "pull requests" },
			provider: "GITHUB",
			kind: "scm.pull_request",
			trend: { label: "Merged in 12 weeks", weeks: weeks(41, 10, 0.3) },
			stages: [
				{
					key: "opened",
					label: "Opened",
					icon: <GitPullRequestIcon aria-hidden className={ICON} />,
					reached: { count: 47, before: 39 },
					query: "opened",
				},
				{ key: "reviewed", label: "First review", icon: <EyeIcon aria-hidden className={ICON} /> },
				{
					key: "approved",
					label: "Approved",
					icon: <GitPullRequestArrowIcon aria-hidden className={ICON} />,
				},
				{
					key: "merged",
					label: "Merged",
					icon: <GitMergeIcon aria-hidden className={ICON} />,
					reached: { count: 38, before: 33 },
					query: "merged",
				},
			],
			steps: [
				{
					key: "first-review",
					label: "to a first review",
					count: 38,
					typical: { q1: 1.5 * HOUR, median: 5 * HOUR, q3: 19 * HOUR, before: 7 * HOUR },
					note: "Automation answers after 2 min",
					waiting: 9,
					query: "step=first-review",
					waitingQuery: "lane=review",
				},
				{
					key: "approval",
					label: "to an approval",
					count: 36,
					typical: { q1: 4 * HOUR, median: 14 * HOUR, q3: 2 * DAY, before: 9 * HOUR },
					waiting: 5,
					query: "step=approval",
					waitingQuery: "lane=changes",
				},
				{
					key: "merge",
					label: "to the merge",
					count: 38,
					typical: { q1: 0.3 * HOUR, median: 2 * HOUR, q3: 9 * HOUR, before: 2 * HOUR },
					waiting: 3,
					query: "step=merge",
					waitingQuery: "lane=approved",
				},
			],
		},
		{
			key: "gitlab-merge-requests",
			title: "Merge requests",
			noun: { one: "merge request", many: "merge requests" },
			provider: "GITLAB",
			kind: "scm.pull_request",
			trend: { label: "Merged in 12 weeks", weeks: weeks(42, 3, 0.1) },
			stages: [
				{
					key: "opened",
					label: "Opened",
					icon: <GitPullRequestIcon aria-hidden className={ICON} />,
					reached: { count: 14, before: 15 },
					query: "gitlab&opened",
				},
				{
					key: "approved",
					label: "Approved",
					icon: <GitPullRequestArrowIcon aria-hidden className={ICON} />,
				},
				{
					key: "merged",
					label: "Merged",
					icon: <GitMergeIcon aria-hidden className={ICON} />,
					reached: { count: 12, before: 12 },
					query: "gitlab&merged",
				},
			],
			steps: [
				{
					key: "approval",
					label: "to an approval",
					count: 12,
					typical: { q1: 6 * HOUR, median: 1.2 * DAY, q3: 4 * DAY, before: 22 * HOUR },
					waiting: 3,
					query: "gitlab&step=approval",
					waitingQuery: "gitlab&lane=review",
				},
				{
					key: "merge",
					label: "to the merge",
					count: 12,
					typical: { q1: HOUR, median: 5 * HOUR, q3: 1.5 * DAY },
					waiting: 1,
					query: "gitlab&step=merge",
					waitingQuery: "gitlab&lane=approved",
				},
			],
		},
	],
	pace: [
		measure("prs-merged", "GITHUB", "scm.pull_request", "Pull requests merged", 11, 1.4, 33),
		measure("reviews", "GITHUB", "scm.pull_request_review", "Reviews", 12, 3.2, 104),
		measure("issues-closed", "GITHUB", "scm.issue", "Issues closed", 13, 0.4, 15),
		measure("mrs-merged", "GITLAB", "scm.pull_request", "Merge requests merged", 14, 0.45, 12),
		measure("approvals", "GITLAB", "scm.pull_request_review", "Approvals", 15, 0.6, 14),
		measure("threads", "SLACK", "chat.thread", "Threads", 16, 0.7, 22),
		measure("documents", "OUTLINE", "docs.document", "Documents revised", 17, 0.2, 2),
		measure("boards", "FIGMA", "design.board", "Boards submitted", 18, 0.05, 0),
	],
	places: {
		quiet: { count: 14, days: 90, query: "places&quiet=90d" },
		rows: [
			group("gh-hephaestus-build", "GITHUB", "scm.organization", "hephaestus-build"),
			place("hephaestus", HEPHAESTUS, 1, weeks(21, 16, 0.4), {
				open: 18,
				waiting: 9,
				peopleCount: 9,
				people: [ada, kemi, gus],
				lastEventAt: minutesBefore(9),
			}),
			place("artemis", ARTEMIS, 1, weeks(22, 5, -0.5), {
				open: 6,
				waiting: 2,
				peopleCount: 4,
				people: [bob, fay, eli],
				lastEventAt: hoursBefore(20),
			}),
			group("gh-ls1intum", "GITHUB", "scm.organization", "ls1intum"),
			place("athena", ATHENA, 1, weeks(23, 3), {
				open: 3,
				waiting: 1,
				peopleCount: 2,
				people: [hana, ivo],
				lastEventAt: daysBefore(2),
			}),
			place("theses", THESES, 1, [4, 6, 2, 5, 1, 0, 0, 0, 0, 0, 0, 0], {
				open: 4,
				waiting: 4,
				peopleCount: 0,
				people: [],
				lastEventAt: daysBefore(51),
				coverage: "History since March",
			}),
			group("gl-aet", "GITLAB", "scm.group", "aet / platform"),
			place("pipelines", PIPELINES, 1, weeks(24, 4), {
				open: 5,
				waiting: 3,
				peopleCount: 3,
				people: [chen, jun, dana],
				lastEventAt: minutesBefore(34),
			}),
			place("infrastructure", INFRASTRUCTURE, 1, weeks(25, 1.2), {
				open: 1,
				waiting: 0,
				peopleCount: 1,
				people: [jun],
				lastEventAt: daysBefore(6),
			}),
			group("slack", "SLACK", "chat.workspace", "AET"),
			place("dev", CHANNEL_DEV, 1, weeks(26, 6), {
				waiting: 2,
				peopleCount: 11,
				people: [dana, ada, kemi],
				lastEventAt: hoursBefore(1),
			}),
			place("thesis-reviews", CHANNEL_THESES, 1, weeks(27, 2, -0.3), {
				waiting: 0,
				peopleCount: 5,
				people: [elodie, fay, hana],
				lastEventAt: daysBefore(3),
			}),
			group("outline", "OUTLINE", "docs.workspace", "AET handbook"),
			place("handbook", HANDBOOK, 1, weeks(28, 1), {
				waiting: 0,
				peopleCount: 2,
				people: [elodie, gus],
				lastEventAt: hoursBefore(5),
			}),
		],
	},
	reviewing: {
		noun: { one: "pull request", many: "pull requests" },
		merged: { byPeople: 44, byAutomationOnly: 7, unreviewed: 2 },
		reviews: 132,
		reviewers: 14,
		halfBy: 3,
		verdicts: { approved: 81, changesRequested: 19, commented: 32 },
	},
	newcomers: {
		thisYear: 7,
		rows: [
			{
				person: kemi,
				first: change(2290, "Hide a contributor from the public page", HEPHAESTUS, "MERGED"),
				at: daysBefore(6),
			},
			{
				person: ivo,
				first: change(88, "Use the workspace time zone for weekly digests", ATHENA),
				at: daysBefore(19),
			},
		],
	},
	year: {
		span: { from: new Date(TODAY - 364 * DAY), to: new Date(TODAY + DAY) },
		noun: { one: "contribution", many: "contributions" },
		days: yearOfDays(5, 9),
		marks: RELEASES.filter(({ minor }) => minor !== true).map(({ key, label, at }) => ({
			key,
			label,
			day: new Date(utcDay(at.getTime())),
		})),
	},
	releases: {
		span: { from: new Date(TODAY - 182 * DAY), to: new Date(TODAY + DAY) },
		milestones: RELEASES,
		next: {
			count: 41,
			noun: { one: "pull request", many: "pull requests" },
			since: "v1.0.0-rc.31",
			query: "merged&unreleased",
		},
	},
};

const manyAges = (seed: number, count: number, spreadDays: number) => {
	const next = sequence(seed);
	return Array.from({ length: count }, () => Math.max(0.3, next() ** 3 * spreadDays * 24));
};

/**
 * An open source repository run mostly by automation, with the counts of a real week: 333 merged
 * in seven days by two people, every change reviewed by a bot within a minute, 244 open issues.
 * It is the far end of every scale, and no person's review time exists for most steps.
 */
export const AUTOMATED_PROJECT: WorkOverviewData = {
	period: {
		label: "the last 7 days",
		previous: "the 7 days before",
		span: { from: new Date(TODAY - 6 * DAY), to: new Date(TODAY + DAY) },
	},
	since: {
		label: "In the last 7 days",
		facts: [
			{
				key: "merged",
				count: 333,
				noun: { one: "pull request merged", many: "pull requests merged" },
				provider: "GITHUB",
				kind: "scm.pull_request",
				query: "merged",
			},
			{
				key: "issues",
				count: 96,
				noun: { one: "issue opened", many: "issues opened" },
				provider: "GITHUB",
				kind: "scm.issue",
				query: "issues&opened",
			},
			{
				key: "releases",
				count: 0,
				noun: { one: "release", many: "releases" },
				provider: "GITHUB",
				kind: "scm.release",
			},
		],
	},
	now: [
		{
			person: ada,
			verb: "merged",
			item: change(8391, "Let drawer actions return to the filtered list", HEPHAESTUS, "MERGED"),
			at: minutesBefore(4),
		},
		{
			person: bob,
			verb: "opened",
			item: change(8396, "Open people and work in one drawer over the list"),
			at: minutesBefore(31),
		},
	],
	waiting: {
		axis: "Open for",
		lanes: [
			lane("review", "Review", <EyeIcon aria-hidden className={ICON} />, [21, 23], 0),
			lane(
				"approved",
				"Approved, not merged",
				<GitMergeIcon aria-hidden className={ICON} />,
				[10],
				4,
			),
			lane(
				"checks",
				"Checks failing",
				<CircleXIcon aria-hidden className={ICON} />,
				[21, 21, 21, 24, 33, 34, 50, 51, 52, 78, 146],
				7,
			),
			lane(
				"draft",
				"Draft",
				<GitPullRequestDraftIcon aria-hidden className={ICON} />,
				[21, 21, 34, 50, 51, 52, 52, 158, 264],
				2,
				true,
			),
			{
				...lane(
					"unanswered",
					"Issues without a reply",
					<CircleDashedIcon aria-hidden className={ICON} />,
					manyAges(31, 222, 190),
					5,
				),
				query: "issues&unanswered",
			},
		],
	},
	flows: [
		{
			key: "github-pull-requests",
			title: "Pull requests",
			kind: "scm.pull_request",
			noun: { one: "pull request", many: "pull requests" },
			provider: "GITHUB",
			stages: [
				{
					key: "opened",
					reached: { count: 341, before: 329 },
					query: "opened",
					label: "Opened",
					icon: <GitPullRequestIcon aria-hidden className={ICON} />,
				},
				{
					key: "reviewed",
					label: "First review by a person",
					icon: <EyeIcon aria-hidden className={ICON} />,
				},
				{
					key: "approved",
					label: "Approved",
					icon: <GitPullRequestArrowIcon aria-hidden className={ICON} />,
					query: "lane=approved",
				},
				{
					key: "merged",
					reached: { count: 333, before: 318 },
					query: "merged",
					label: "Merged",
					icon: <GitMergeIcon aria-hidden className={ICON} />,
				},
			],
			steps: [
				{
					key: "first-review",
					label: "got a review by a person",
					count: 3,
					note: "Automation reviewed all 333 after 1 min",
					query: "step=first-review",
				},
				{
					key: "approval",
					waiting: 3,
					waitingQuery: "lane=review",
					label: "to an approval",
					count: 333,
					typical: { q1: 0.5 * HOUR, median: 1.1 * HOUR, q3: 2.9 * HOUR },
					query: "step=approval",
				},
				{
					key: "merge",
					waiting: 18,
					waitingQuery: "lane=approved",
					label: "to the merge",
					count: 333,
					typical: { q1: 0.1 * HOUR, median: 0.3 * HOUR, q3: 0.6 * HOUR },
					query: "step=merge",
				},
			],
		},
	],
	pace: [
		{
			...measure("prs-merged", "GITHUB", "scm.pull_request", "Pull requests merged", 41, 1, 167),
			bucket: "DAY",
			buckets: [38, 52, 61, 44, 71, 49, 18].map((count, index) => ({
				start: TODAY - (6 - index) * DAY,
				count,
			})),
			total: 333,
		},
		{
			...measure("reviews", "GITHUB", "scm.pull_request_review", "Reviews by people", 42, 1, 9),
			buckets: [1, 0, 0, 2, 0, 0, 0].map((count, index) => ({
				start: TODAY - (6 - index) * DAY,
				count,
			})),
			total: 3,
		},
		{
			...measure("issues-opened", "GITHUB", "scm.issue", "Issues opened", 43, 1, 61),
			buckets: [9, 14, 22, 11, 19, 17, 4].map((count, index) => ({
				start: TODAY - (6 - index) * DAY,
				count,
			})),
			total: 96,
		},
		{
			...measure("issues-closed", "GITHUB", "scm.issue", "Issues closed", 44, 1, 70),
			buckets: [7, 11, 9, 13, 16, 12, 4].map((count, index) => ({
				start: TODAY - (6 - index) * DAY,
				count,
			})),
			total: 72,
		},
	],
	reviewing: {
		noun: { one: "pull request", many: "pull requests" },
		merged: { byPeople: 3, byAutomationOnly: 330, unreviewed: 0 },
		reviews: 3,
		reviewers: 2,
		halfBy: 1,
		verdicts: { approved: 2, changesRequested: 0, commented: 1 },
	},
	year: {
		span: { from: new Date(TODAY - 364 * DAY), to: new Date(TODAY + DAY) },
		noun: { one: "contribution", many: "contributions" },
		days: yearOfDays(8, 60),
		marks: [],
	},
	releases: {
		span: { from: new Date(TODAY - 91 * DAY), to: new Date(TODAY + DAY) },
		milestones: RELEASES,
		next: {
			count: 1120,
			noun: { one: "pull request", many: "pull requests" },
			since: "v1.0.0-rc.31",
			query: "merged&unreleased",
		},
	},
};

/** A seminar team in its second week: four people, one repository, too few changes for a typical time. */
export const SEMINAR_TEAM: WorkOverviewData = {
	period,
	since: {
		label: "In the last 7 days",
		facts: [
			{
				key: "merged",
				count: 1,
				noun: { one: "pull request merged", many: "pull requests merged" },
				provider: "GITHUB",
				kind: "scm.pull_request",
				query: "merged",
			},
		],
	},
	now: [
		{ person: hana, verb: "opened", item: change(7, "Add the login form"), at: hoursBefore(3) },
		{
			person: jun,
			verb: "commented on",
			item: change(5, "Set up the continuous integration"),
			at: daysBefore(1),
		},
	],
	waiting: {
		axis: "Open for",
		lanes: [
			lane("review", "Review", <EyeIcon aria-hidden className={ICON} />, [3, 50], 0),
			lane(
				"changes",
				"Changes by the author",
				<MessageSquareDiffIcon aria-hidden className={ICON} />,
				[],
				3,
			),
			lane(
				"approved",
				"Approved, not merged",
				<GitMergeIcon aria-hidden className={ICON} />,
				[],
				6,
			),
		],
	},
	flows: [
		{
			key: "github-pull-requests",
			title: "Pull requests",
			kind: "scm.pull_request",
			noun: { one: "pull request", many: "pull requests" },
			provider: "GITHUB",
			stages: [
				{
					key: "opened",
					reached: { count: 3, before: 5 },
					query: "opened",
					label: "Opened",
					icon: <GitPullRequestIcon aria-hidden className={ICON} />,
				},
				{
					key: "reviewed",
					label: "First review",
					icon: <EyeIcon aria-hidden className={ICON} />,
				},
				{
					key: "merged",
					reached: { count: 1, before: 4 },
					query: "merged",
					label: "Merged",
					icon: <GitMergeIcon aria-hidden className={ICON} />,
				},
			],
			steps: [
				{
					key: "first-review",
					waiting: 2,
					waitingQuery: "lane=review",
					label: "got a first review",
					count: 3,
					query: "step=first-review",
				},
				{ key: "merge", label: "merged", count: 1, query: "step=merge" },
			],
		},
	],
	pace: [
		measure("prs-merged", "GITHUB", "scm.pull_request", "Pull requests merged", 51, 0.04, 0),
		measure("reviews", "GITHUB", "scm.pull_request_review", "Reviews", 52, 0.1, 0),
	],
	newcomers: {
		thisYear: 4,
		rows: [
			{ person: hana, first: change(7, "Add the login form"), at: hoursBefore(3) },
			{ person: jun, first: change(5, "Set up the continuous integration"), at: daysBefore(2) },
		],
	},
};

/** A workspace that has just connected its first tool. */
export const NOTHING_YET: WorkOverviewData = {
	period,
	since: { label: "In the last 7 days", facts: [] },
};
