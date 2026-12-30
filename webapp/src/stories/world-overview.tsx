import {
	CircleDashedIcon,
	CircleXIcon,
	EyeIcon,
	GitMergeIcon,
	GitPullRequestDraftIcon,
	MessageSquareDiffIcon,
} from "lucide-react";
import type { ReactNode } from "react";

import type {
	Noun,
	OverviewAttention,
	OverviewCoverage,
	OverviewFact,
	OverviewFlow,
	OverviewItem,
	OverviewMeasure,
	OverviewNewcomer,
	OverviewOpenWork,
	OverviewPlace,
	OverviewPlaceTable,
	OverviewPractices,
	OverviewReleases,
	OverviewReviewing,
	OverviewSince,
	OverviewWaitingForReview,
	OverviewYear,
	WorkOverviewData,
} from "@/areas/work/overview/work-overview";
import { MIN_FOR_MEDIAN, quartiles } from "@/components/patterns/metrics/age-scale";
import { unavailableText } from "@/integrations/items/ladder";
import { DATE_LOCALE, formatTime } from "@/lib/dates";
import { isVisibleReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { STORY_NOW } from "@/stories/story-clock";

import {
	eventsOf,
	findPlace,
	itemsIn,
	itemReference,
	placeIdsUnder,
	placeReference,
	releasesIn,
	reviewResults,
	since,
	userInfo,
	waitingForReview,
	workItem,
	type WorldScope,
} from "./world/world-api";
import {
	buildWorld,
	type Tool,
	type World,
	type WorldEvent,
	type WorldItem,
	type WorldPlace,
	type WorldSize,
} from "./world/world-model";
import { selectPeople } from "./world/world-people-api";
import { practiceReview } from "./world/world-practice";
import { DAY, WEEK } from "./world/world-types";

/**
 * The overview of the story world, for the whole workspace or for one place: every part of
 * `WorkOverviewData` counted from the world's items and events, so a story shows the amounts and
 * the extremes of real work and no hand-picked number.
 *
 * Who reads is the world's own fact (`world.viewer`).
 *
 * Each tool keeps its own words and its own counts. Nothing here adds two tools up, orders by an
 * amount, or puts a number beside a person.
 */
export interface WorldOverviewOptions {
	/** A place with everything below it. A team stands for the repositories that it reaches. */
	placeId?: string;
	days?: 7 | 30;
}

const worlds = new Map<WorldSize, World>();

/**
 * The world of one size on the story clock, built once. The components take "now" from `useNow`,
 * which Storybook pins to the story clock, so a world on its own fixed clock would show wrong ages.
 */
export function overviewWorld(size: WorldSize = "normal"): World {
	const known = worlds.get(size);
	if (known !== undefined) {
		return known;
	}
	const world = buildWorld({ size, now: new Date(STORY_NOW) });
	worlds.set(size, world);
	return world;
}

const ICON = "size-4 shrink-0 text-muted-foreground";
const PULL_REQUEST: Noun = { one: "pull request", many: "pull requests" };
const MERGE_REQUEST: Noun = { one: "merge request", many: "merge requests" };

const TREND_WEEKS = 12;
const PRACTICE_PLACES = 3;
const NEWEST_PROBLEMS = 5;

const WEEKDAY = new Intl.DateTimeFormat(DATE_LOCALE, { weekday: "long" });

const TEAM = "scm.team";
/** The places that hold work themselves. An organization, a group or a workspace only groups them. */
const HOLDS_WORK = new Set(["scm.repository", "chat.channel", "docs.collection", "design.project"]);
/** The kinds whose work has an open state and a review: a repository, a project, a team. */
const HOLDS_CHANGES = new Set(["scm.repository", TEAM]);
/** The tools whose places hold pull requests or merge requests, in the order of the world's tools. */
const CHANGE_TOOLS = ["GITHUB", "GITLAB"] as const;
type ChangeTool = (typeof CHANGE_TOOLS)[number];
const CHANGES: Record<ChangeTool, { key: string; title: string; noun: Noun }> = {
	GITHUB: { key: "github-pull-requests", title: "Pull requests", noun: PULL_REQUEST },
	GITLAB: { key: "gitlab-merge-requests", title: "Merge requests", noun: MERGE_REQUEST },
};
/** The kind of a request in a query of work. */
const CHANGE_KIND: Record<ChangeTool, string> = {
	GITHUB: "github.pull_request",
	GITLAB: "gitlab.merge_request",
};

interface Scope {
	world: World;
	/** The one place of the scope, for a query. The workspace has none. */
	placeId?: string;
	/** What a read of the world takes: the workspace, one place, or each repository of a team. */
	reads: readonly WorldScope[];
	/** Every place of the scope. */
	placeIds: ReadonlySet<string>;
	/** The places that the scope holds, in the order of the world: every place but the scope itself. */
	held: readonly WorldPlace[];
	tools: ReadonlySet<Tool>;
	now: number;
	days: number;
	/** The start of the period, and of the period before it. Both periods are whole rolling days. */
	from: number;
	before: number;
	items: readonly WorldItem[];
	itemById: ReadonlyMap<string, WorldItem>;
	/** Oldest first. */
	events: readonly WorldEvent[];
	eventsByPlace: ReadonlyMap<string, readonly WorldEvent[]>;
	/** The ids of people. A bot or an automation is not in it. */
	persons: ReadonlySet<number>;
}

function rootsOf(world: World, placeId: string | undefined): WorldPlace[] {
	if (placeId === undefined) {
		return world.places.filter((place) => place.parentId === undefined);
	}
	const place = findPlace(world, placeId);
	if (place.kind !== TEAM) {
		return [place];
	}
	// A team has no work of its own: its scope is the repositories that it reaches.
	return world.places.filter((entry) => place.repositoryIds.includes(entry.id));
}

function scopeOf(world: World, placeId: string | undefined, days: number): Scope {
	const roots = rootsOf(world, placeId);
	const placeIds = new Set(roots.flatMap((root) => [...placeIdsUnder(world, root.id)]));
	const items = world.items.filter((item) => placeIds.has(item.placeId));
	const itemById = new Map(items.map((item) => [item.id, item]));
	const events: WorldEvent[] = [];
	const eventsByPlace = new Map<string, WorldEvent[]>();
	for (const event of world.events) {
		const item = itemById.get(event.itemId);
		if (item === undefined) {
			continue;
		}
		events.push(event);
		const ofPlace = eventsByPlace.get(item.placeId);
		if (ofPlace === undefined) {
			eventsByPlace.set(item.placeId, [event]);
		} else {
			ofPlace.push(event);
		}
	}
	const now = world.now.getTime();
	return {
		world,
		placeId,
		reads: placeId === undefined ? [{}] : roots.map((root) => ({ placeId: root.id })),
		placeIds,
		held: world.places.filter((place) => placeIds.has(place.id) && place.id !== placeId),
		tools: new Set(
			world.places
				.filter((place) => placeIds.has(place.id) && HOLDS_WORK.has(place.kind))
				.map((place) => place.tool),
		),
		now,
		days,
		from: now - days * DAY,
		before: now - 2 * days * DAY,
		items,
		itemById,
		events,
		eventsByPlace,
		persons: new Set(
			world.people.filter((person) => person.kind === "PERSON").map((person) => person.id),
		),
	};
}

const utcDay = (time: number): number => {
	const day = new Date(time);
	return Date.UTC(day.getUTCFullYear(), day.getUTCMonth(), day.getUTCDate());
};
const isChange = (item: WorldItem) => item.kind === "scm.pull_request";
const isOpenChange = (item: WorldItem) => isChange(item) && item.state === "OPEN";
const mergedBetween = (item: WorldItem, from: number, to: number) =>
	item.state === "MERGED" &&
	item.closedAt !== undefined &&
	item.closedAt.getTime() >= from &&
	item.closedAt.getTime() < to;
/** A pull request, a merge request or an issue as its tool draws it. Work that the reader may not open has no row. */
const workOf = (world: World, item: WorldItem) =>
	item.readable && item.kind.startsWith("scm.") ? workItem(world, item) : undefined;
const overviewItem = (world: World, item: WorldItem): OverviewItem => ({
	id: item.id,
	reference: itemReference(world, item),
	work: workOf(world, item),
});
/**
 * The query of work behind a number, in the keys of the API: what the number counts, then the
 * place when the scope is one.
 */
const queryOf = (scope: Scope, what: string) =>
	scope.placeId === undefined ? what : `${what}&place=${scope.placeId}`;
const utcDate = (time: number) => new Date(time).toISOString().slice(0, 10);
/** The period of the overview, as two UTC days. */
const inPeriod = (scope: Scope) => `from=${utcDate(scope.from)}&to=${utcDate(scope.now)}`;
const plural = (count: number, noun: Noun) =>
	`${formatNumber(count)} ${count === 1 ? noun.one : noun.many}`;
const capitalised = (words: string) => words.charAt(0).toUpperCase() + words.slice(1);
/** Whether a person did it, and not a bot or an automation. An event without an actor counts as a person's. */
const byAPerson = (scope: Scope, actorId: number | undefined) =>
	actorId === undefined || scope.persons.has(actorId);
const byTheAuthor = (item: WorldItem, actorId: number | undefined) =>
	actorId !== undefined && actorId === item.authorId;
const oldestOf = (dates: readonly (Date | undefined)[]): Date | undefined => {
	let oldest: Date | undefined;
	for (const date of dates) {
		if (date !== undefined && (oldest === undefined || date < oldest)) {
			oldest = date;
		}
	}
	return oldest;
};

// Open work

type LaneKey = "review" | "unrequested" | "changes" | "approved" | "checks" | "draft";
const LANES: readonly { key: LaneKey; label: string; state: string; icon: ReactNode }[] = [
	{
		key: "review",
		label: "Review requested",
		state: "state=open&waits=review",
		icon: <EyeIcon aria-hidden className={ICON} />,
	},
	{
		key: "unrequested",
		label: "No review requested",
		state: "state=open&waits=request",
		icon: <CircleDashedIcon aria-hidden className={ICON} />,
	},
	{
		key: "changes",
		label: "Changes requested",
		state: "state=open&waits=changes",
		icon: <MessageSquareDiffIcon aria-hidden className={ICON} />,
	},
	{
		key: "approved",
		label: "Approved",
		state: "state=open&stage=approved",
		icon: <GitMergeIcon aria-hidden className={ICON} />,
	},
	{
		key: "checks",
		label: "Checks failing",
		state: "state=open&waits=checks",
		icon: <CircleXIcon aria-hidden className={ICON} />,
	},
	{
		key: "draft",
		label: "Draft",
		state: "state=draft",
		icon: <GitPullRequestDraftIcon aria-hidden className={ICON} />,
	},
];
/** GitLab has pipelines and no checks. Every other state has one word in both tools. */
const laneLabel = (lane: { key: LaneKey; label: string }, tool: Tool) =>
	lane.key === "checks" && tool === "GITLAB" ? "Pipeline failed" : lane.label;

const reviewRequested = (item: WorldItem) =>
	item.requestedTeamIds.length > 0 ||
	item.reviewers.some((reviewer) => reviewer.state === "REQUESTED");

/**
 * The one lane of an open change: what must happen first before it can move. A draft waits for
 * its author whatever else is true. Then a red build, because nobody reviews or merges over it.
 * Then the verdict of the reviews. Then a request that nobody answered. In the last lane nobody
 * is asked: there is no reviewer, or a reviewer commented and gave no verdict.
 */
function laneOf(item: WorldItem): LaneKey {
	if (item.isDraft) {
		return "draft";
	}
	if (item.checks === "FAILURE") {
		return "checks";
	}
	if (item.reviewDecision === "CHANGES_REQUESTED") {
		return "changes";
	}
	if (item.reviewDecision === "APPROVED") {
		return "approved";
	}
	return reviewRequested(item) ? "review" : "unrequested";
}

/** A change as its tool writes it. A change that the reader may not open keeps its title closed. */
function changeLabel(item: WorldItem): string {
	if (!item.readable) {
		return unavailableText;
	}
	const mark = item.tool === "GITLAB" ? "!" : "#";
	return item.number === undefined ? item.title : `${mark}${item.number} ${item.title}`;
}

/**
 * The open pull requests, and the open merge requests, each by its state in its tool. A tool
 * whose requests are all closed keeps its entry with no lane: the page then says that none is open.
 */
function openWorkOf(scope: Scope): OverviewOpenWork[] {
	return CHANGE_TOOLS.filter((tool) =>
		scope.items.some((item) => item.tool === tool && isChange(item)),
	).map((tool) => {
		const open = scope.items.filter((item) => item.tool === tool && isOpenChange(item));
		return {
			key: CHANGES[tool].key,
			title: `Open ${CHANGES[tool].noun.many}`,
			provider: tool,
			axis: "Open for",
			query: queryOf(scope, `kind=${CHANGE_KIND[tool]}&state=open`),
			lanes: LANES.map((lane) => ({
				key: lane.key,
				label: laneLabel(lane, tool),
				icon: lane.icon,
				query: queryOf(scope, `kind=${CHANGE_KIND[tool]}&${lane.state}`),
				items: open
					.filter((item) => laneOf(item) === lane.key)
					.map((item) => ({
						key: item.id,
						label: changeLabel(item),
						since: item.createdAt,
						reference: itemReference(scope.world, item),
						work: workOf(scope.world, item),
					})),
			})).filter((lane) => lane.items.length > 0),
		};
	});
}

/**
 * The open requests of every tool that wait for a review: the lane "Review requested" of each
 * tool, under the tool's word for its requests.
 */
function waitingForReviewOf(
	scope: Scope,
	open: readonly OverviewOpenWork[],
): OverviewWaitingForReview | undefined {
	const lanes = CHANGE_TOOLS.flatMap((tool) => {
		const lane = open
			.find(({ provider }) => provider === tool)
			?.lanes.find(({ key }) => key === "review");
		return lane === undefined
			? []
			: [
					{
						key: tool,
						label: CHANGES[tool].title,
						provider: tool,
						query: lane.query,
						items: lane.items,
					},
				];
	});
	return lanes.length > 0
		? {
				lanes,
				axis: "Open for",
				query: queryOf(scope, "kind=scm.pull_request&state=open&waits=review"),
			}
		: undefined;
}

// What waits for the reader

/** When the last review that requested changes came. */
function changesRequestedAt(world: World, item: WorldItem): Date | undefined {
	let last: Date | undefined;
	for (const event of eventsOf(world, item.id)) {
		if (event.kind === "REVIEW_CHANGES_REQUESTED") {
			last = event.at;
		}
	}
	return last;
}

/**
 * What waits for the reader, by its state in the tool: the review requests to them that nobody
 * answered, and their own open requests that a reviewer or the build sent back. The world has no
 * time of a check or a pipeline, so that state says no "oldest".
 */
function attentionOf(scope: Scope): OverviewAttention[] | undefined {
	const { world } = scope;
	const { personId } = world.viewer;
	const requests = scope.reads.flatMap((read) => waitingForReview(world, { ...read, personId }));
	const own = scope.items.filter(
		(item) => isOpenChange(item) && item.readable && item.authorId === personId,
	);
	const states = CHANGE_TOOLS.flatMap((tool): OverviewAttention[] => {
		const path = tool.toLowerCase();
		const kind = `kind=${CHANGE_KIND[tool]}`;
		const mine = `${kind}&state=open&person=me&role=author`;
		const asked = requests.filter(
			(request) => scope.itemById.get(String(request.item.id))?.tool === tool,
		);
		const sentBack = own.filter(
			(item) => item.tool === tool && item.reviewDecision === "CHANGES_REQUESTED",
		);
		const red = own.filter((item) => item.tool === tool && item.checks === "FAILURE");
		return [
			{
				key: `${path}-review-requests`,
				label: "Review requests",
				count: asked.length,
				oldest: oldestOf(asked.map((request) => request.requestedAt)),
				provider: tool,
				kind: "scm.pull_request_review",
				query: queryOf(scope, `${kind}&waits=review&waitsFor=me`),
			},
			{
				key: `${path}-changes-requested`,
				label: "Changes requested",
				count: sentBack.length,
				oldest: oldestOf(sentBack.map((item) => changesRequestedAt(world, item))),
				provider: tool,
				kind: "scm.pull_request_review",
				query: queryOf(scope, `${mine}&waits=changes`),
			},
			{
				key: `${path}-checks`,
				label: tool === "GITLAB" ? "Failed pipelines" : "Failing checks",
				count: red.length,
				provider: tool,
				kind: "scm.pull_request",
				query: queryOf(scope, `${mine}&waits=checks`),
			},
		];
	}).filter((state) => state.count > 0);
	return states.length > 0 ? states : undefined;
}

// Since the reader last looked

/** What happened since the reader's last visit. A reader without a visit has no such moment. */
function sinceOf(scope: Scope): OverviewSince | undefined {
	const { world, itemById } = scope;
	const moment = world.visits.at(-1);
	if (moment === undefined) {
		return undefined;
	}
	const merged = new Map<Tool, number>();
	let releases = 0;
	let documents = 0;
	for (const read of scope.reads) {
		const news = since(world, moment, read);
		for (const work of news.merged) {
			const tool = itemById.get(String(work.id))?.tool;
			if (tool !== undefined) {
				merged.set(tool, (merged.get(tool) ?? 0) + 1);
			}
		}
		releases += news.releases.length;
		documents += news.documentsChanged.length;
	}
	// The read of the world has no threads with new replies and no boards: these two come from the events.
	const threads = new Set<string>();
	const boards = new Set<string>();
	for (const event of scope.events) {
		if (event.at < moment || itemById.get(event.itemId)?.readable !== true) {
			continue;
		}
		if (event.kind === "REPLIED") {
			threads.add(event.itemId);
		} else if (event.kind === "SUBMITTED") {
			boards.add(event.itemId);
		}
	}
	const facts: (OverviewFact & { provider: Tool; query: string })[] = [
		{
			key: "merged",
			count: merged.get("GITHUB") ?? 0,
			noun: { one: "pull request merged", many: "pull requests merged" },
			provider: "GITHUB",
			kind: "scm.pull_request",
			query: "kind=github.pull_request&state=merged",
		},
		{
			key: "mr-merged",
			count: merged.get("GITLAB") ?? 0,
			noun: { one: "merge request merged", many: "merge requests merged" },
			provider: "GITLAB",
			kind: "scm.pull_request",
			query: "kind=gitlab.merge_request&state=merged",
		},
		{
			key: "releases",
			count: releases,
			noun: { one: "release", many: "releases" },
			provider: "GITHUB",
			kind: "scm.release",
			query: "kind=github.release",
		},
		{
			key: "threads",
			count: threads.size,
			noun: { one: "thread with new replies", many: "threads with new replies" },
			provider: "SLACK",
			kind: "chat.thread",
			query: "kind=slack.thread&activity=replied",
		},
		{
			key: "documents",
			count: documents,
			noun: { one: "document updated", many: "documents updated" },
			provider: "OUTLINE",
			kind: "docs.document",
			query: "kind=outline.document",
		},
		{
			key: "boards",
			count: boards.size,
			noun: { one: "board submitted", many: "boards submitted" },
			provider: "FIGMA",
			kind: "design.board",
			query: "kind=figma.board&activity=submitted",
		},
	];
	return {
		label: `Since ${WEEKDAY.format(moment)}, ${formatTime(moment)}`,
		facts: facts
			.filter((fact) => scope.tools.has(fact.provider))
			.map((fact) => ({ ...fact, query: queryOf(scope, `${fact.query}&from=last-visit`) })),
	};
}

// Time to merge

interface Passage {
	opened: number;
	/** The first code review of a person who is not the author. A bot's review is not one. */
	reviewed?: number;
	/** The first approval of such a person. */
	approved?: number;
	merged?: number;
}
type Moment = keyof Passage;

/**
 * The steps on the way to the merge, by their standard names. GitLab has approvals and no review
 * with a verdict before them, so its way has no first review.
 */
const STEPS: Record<
	ChangeTool,
	readonly { key: string; label: string; from: Moment; to: Moment }[]
> = {
	GITHUB: [
		{ key: "first-review", label: "Time to first review", from: "opened", to: "reviewed" },
		{
			key: "first-review-to-approval",
			label: "First review to approval",
			from: "reviewed",
			to: "approved",
		},
		{ key: "approval-to-merge", label: "Approval to merge", from: "approved", to: "merged" },
	],
	GITLAB: [
		{ key: "approval", label: "Time to approval", from: "opened", to: "approved" },
		{ key: "approval-to-merge", label: "Approval to merge", from: "approved", to: "merged" },
	],
};

function passageOf(scope: Scope, item: WorldItem): Passage {
	const passage: Passage = {
		opened: item.createdAt.getTime(),
		merged: item.state === "MERGED" ? item.closedAt?.getTime() : undefined,
	};
	for (const event of eventsOf(scope.world, item.id)) {
		const { actorId } = event;
		if (
			!event.kind.startsWith("REVIEW_") ||
			byTheAuthor(item, actorId) ||
			!byAPerson(scope, actorId)
		) {
			continue;
		}
		const at = event.at.getTime();
		passage.reviewed ??= at;
		if (event.kind === "REVIEW_APPROVED") {
			passage.approved ??= at;
		}
	}
	return passage;
}

/** The time of each request that has both moments. A request without one of them is not in it. */
function timesBetween(passages: readonly Passage[], from: Moment, to: Moment): number[] {
	const times: number[] = [];
	for (const passage of passages) {
		const start = passage[from];
		const end = passage[to];
		if (start !== undefined && end !== undefined) {
			times.push(Math.max(0, end - start));
		}
	}
	return times;
}

/** The median with the middle 50%, and the median of the period before. Too few durations have none. */
function typicalOf(times: readonly number[], before: readonly number[]) {
	const typical = times.length < MIN_FOR_MEDIAN ? undefined : quartiles(times);
	return (
		typical && {
			...typical,
			before: before.length < MIN_FOR_MEDIAN ? undefined : quartiles(before)?.median,
		}
	);
}

/** The requests of one tool that merged in the period: how many, how long, and how long each step took. */
function flowOf(scope: Scope, tool: ChangeTool): OverviewFlow | undefined {
	const { from, before, now, world } = scope;
	const changes = scope.items.filter((item) => item.tool === tool && isChange(item));
	if (changes.length === 0) {
		return undefined;
	}
	const kind = `kind=${CHANGE_KIND[tool]}`;
	const mergedIn = (start: number, end: number) =>
		changes.filter((item) => mergedBetween(item, start, end)).map((item) => passageOf(scope, item));
	const merged = mergedIn(from, now);
	const mergedBefore = mergedIn(before, from);
	const firstWeek = world.weekStarts.at(-TREND_WEEKS)?.getTime() ?? world.from.getTime();
	const weeks = Array.from({ length: TREND_WEEKS }, () => 0);
	for (const item of changes) {
		const week =
			item.state === "MERGED" && item.closedAt !== undefined
				? Math.floor((item.closedAt.getTime() - firstWeek) / WEEK)
				: -1;
		if (week >= 0 && week < TREND_WEEKS) {
			weeks[week] = (weeks[week] ?? 0) + 1;
		}
	}
	return {
		...CHANGES[tool],
		provider: tool,
		kind: "scm.pull_request",
		merged: {
			count: merged.length,
			before: mergedBefore.length,
			query: queryOf(scope, `${kind}&state=merged&${inPeriod(scope)}`),
		},
		total: typicalOf(
			timesBetween(merged, "opened", "merged"),
			timesBetween(mergedBefore, "opened", "merged"),
		),
		steps: STEPS[tool].map((step) => {
			const times = timesBetween(merged, step.from, step.to);
			return {
				key: step.key,
				label: step.label,
				count: times.length,
				typical: typicalOf(times, timesBetween(mergedBefore, step.from, step.to)),
				query: queryOf(scope, `${kind}&measure=${step.key}&${inPeriod(scope)}`),
			};
		}),
		weeks,
	};
}

// Measures

interface Measure {
	key: string;
	tool: Tool;
	/** The kind of work that the measure counts. A scope that never held it has no such measure. */
	kind: WorldItem["kind"];
	label: string;
	codes: readonly string[];
	/** What the measure counts, in the keys of a query of work. */
	query: string;
	/** Count each piece of work once a day and once in the period, however often it changed. */
	once?: boolean;
}

/** What a flow or the code reviews already say is not counted a second time. */
const MEASURES: readonly Measure[] = [
	{
		key: "github-issues-closed",
		query: "kind=github.issue&state=closed",
		tool: "GITHUB",
		kind: "scm.issue",
		label: "Issues closed",
		codes: ["ISSUE_CLOSED"],
	},
	{
		key: "gitlab-issues-closed",
		query: "kind=gitlab.issue&state=closed",
		tool: "GITLAB",
		kind: "scm.issue",
		label: "Issues closed",
		codes: ["ISSUE_CLOSED"],
	},
	{
		key: "slack-messages",
		query: "tool=slack&activity=message",
		tool: "SLACK",
		kind: "chat.thread",
		label: "Messages",
		codes: ["CREATED", "REPLIED"],
	},
	{
		key: "outline-documents-updated",
		query: "kind=outline.document&activity=revised",
		tool: "OUTLINE",
		kind: "docs.document",
		label: "Documents updated",
		codes: ["REVISED"],
		once: true,
	},
	{
		key: "figma-boards-submitted",
		query: "kind=figma.board&activity=submitted",
		tool: "FIGMA",
		kind: "design.board",
		label: "Boards submitted",
		codes: ["SUBMITTED"],
	},
];

function measureOf(scope: Scope, measure: Measure): OverviewMeasure {
	const firstDay = utcDay(scope.from);
	// The period is whole rolling days, and a bar is a UTC day: the first and the last bar are part days.
	const days = Array.from(
		{ length: Math.round((utcDay(scope.now) - firstDay) / DAY) + 1 },
		() => new Set<string>(),
	);
	const total = new Set<string>();
	const previous = new Set<string>();
	for (const [index, event] of scope.events.entries()) {
		const at = event.at.getTime();
		if (
			at < scope.before ||
			!measure.codes.includes(event.kind) ||
			scope.itemById.get(event.itemId)?.tool !== measure.tool
		) {
			continue;
		}
		const counted = measure.once === true ? event.itemId : String(index);
		if (at < scope.from) {
			previous.add(counted);
		} else {
			total.add(counted);
			days[Math.round((utcDay(at) - firstDay) / DAY)]?.add(counted);
		}
	}
	return {
		key: measure.key,
		provider: measure.tool,
		kind: measure.kind,
		label: measure.label,
		total: total.size,
		previous: previous.size,
		bucket: "DAY",
		buckets: days.map((day, index) => ({ start: firstDay + index * DAY, count: day.size })),
		query: queryOf(scope, `${measure.query}&${inPeriod(scope)}`),
	};
}

// Repositories, projects, channels, collections, teams

/** What a place counts: its own work, or for a team the work that its members opened in its tool. */
function workIn(scope: Scope, place: WorldPlace): { items: WorldItem[]; events: WorldEvent[] } {
	if (place.kind !== TEAM) {
		return {
			items: scope.items.filter((item) => item.placeId === place.id),
			events: [...(scope.eventsByPlace.get(place.id) ?? [])],
		};
	}
	const items = itemsIn(scope.world, { placeId: place.id }).filter((item) =>
		scope.itemById.has(item.id),
	);
	return {
		items,
		events: items
			.flatMap((item) => eventsOf(scope.world, item.id))
			.sort((one, other) => one.at.getTime() - other.at.getTime()),
	};
}

function placeRow(scope: Scope, place: WorldPlace): OverviewPlace {
	const { world } = scope;
	const parent = world.places.find((entry) => entry.id === place.parentId);
	const named = {
		key: place.id,
		reference: placeReference(place),
		parent: parent?.readable === true ? parent.name : undefined,
	};
	// A place that the reader may not open keeps only that it exists: no count, nobody, no time.
	if (!place.readable) {
		return { ...named, weeks: [], peopleCount: 0, people: [] };
	}
	const { items, events } = workIn(scope, place);
	const firstWeek = world.weekStarts.at(-TREND_WEEKS)?.getTime() ?? world.from.getTime();
	const weeks = Array.from({ length: TREND_WEEKS }, () => 0);
	for (const event of events) {
		const week = Math.floor((event.at.getTime() - firstWeek) / WEEK);
		if (week >= 0 && week < TREND_WEEKS) {
			weeks[week] = (weeks[week] ?? 0) + 1;
		}
	}
	const people: number[] = [];
	for (let index = events.length - 1; index >= 0; index -= 1) {
		const event = events[index];
		if (event === undefined || event.at.getTime() < scope.from) {
			break;
		}
		const { actorId } = event;
		if (actorId !== undefined && scope.persons.has(actorId) && !people.includes(actorId)) {
			people.push(actorId);
		}
	}
	const open = items.filter(isOpenChange);
	// A channel, a collection and a board have no open state and no review.
	const hasChanges = HOLDS_CHANGES.has(place.kind);
	return {
		...named,
		weeks,
		open: hasChanges ? open.length : undefined,
		reviewRequested: hasChanges
			? open.filter((item) => laneOf(item) === "review").length
			: undefined,
		peopleCount: people.length,
		people: people.slice(0, 3).map((personId) => userInfo(world, personId, place.tool)),
		lastActivityAt: events.at(-1)?.at,
	};
}

/**
 * One table for each kind of place of each tool that the scope holds, in the order of the world.
 * A row stands by its latest activity, and a place where nothing ever happened stands last.
 */
function placeTablesOf(scope: Scope): OverviewPlaceTable[] {
	const kinds = new Map<string, WorldPlace[]>();
	for (const place of scope.held) {
		if (HOLDS_WORK.has(place.kind) || place.kind === TEAM) {
			const key = `${place.tool.toLowerCase()}:${place.kind}`;
			kinds.set(key, [...(kinds.get(key) ?? []), place]);
		}
	}
	const tables: OverviewPlaceTable[] = [];
	for (const [key, places] of kinds) {
		const [first] = places;
		if (first === undefined) {
			continue;
		}
		tables.push({
			key,
			title: capitalised(first.noun.many),
			noun: first.noun,
			provider: first.tool,
			openLabel: HOLDS_CHANGES.has(first.kind)
				? `Open ${(first.tool === "GITLAB" ? MERGE_REQUEST : PULL_REQUEST).many}`
				: undefined,
			rows: places
				.map((place) => placeRow(scope, place))
				.sort(
					(one, other) =>
						(other.lastActivityAt?.getTime() ?? 0) - (one.lastActivityAt?.getTime() ?? 0),
				),
			total: places.length,
			query: queryOf(scope, `tool=${first.tool.toLowerCase()}&kind=${first.kind}`),
		});
	}
	return tables;
}

// What the numbers rest on

/**
 * The places of the scope whose history the world read with a gap. The history of the world
 * starts before every period, and it was read minutes ago: neither is worth a word.
 */
function coverageOf(scope: Scope): OverviewCoverage | undefined {
	const { world } = scope;
	const gaps = new Set(
		selectPeople(world)
			.places.places.filter(
				(place) => scope.placeIds.has(place.key) && place.coverage?.complete === false,
			)
			.map((place) => place.key),
	);
	const first = world.places.find((place) => gaps.has(place.id));
	if (first === undefined) {
		return undefined;
	}
	// One kind of one tool has one word. The world has a gap in one kind only.
	const sameKind = world.places.filter(
		(place) =>
			scope.placeIds.has(place.id) && place.tool === first.tool && place.kind === first.kind,
	);
	return {
		incomplete: {
			count: sameKind.filter((place) => gaps.has(place.id)).length,
			of: sameKind.length,
			noun: first.noun,
		},
	};
}

// Review results

type Problem = OverviewPractices["newest"][number] & { placeId: string };

/** The open problems: each result of open work that the last review of Hephaestus did not find met. Newest first. */
function openProblems(scope: Scope): Problem[] {
	const problems: Problem[] = [];
	for (const item of scope.items.filter((work) => work.state === "OPEN" && work.readable)) {
		const review = practiceReview(scope.world, item);
		const head = review?.commits.at(-1)?.sha;
		for (const point of review?.points ?? []) {
			// A problem of the last commit was found when its review was recorded. An older one was
			// found with the commit that first had it, and the world keeps only the time of that push.
			const found =
				point.firstSeenSha === head
					? undefined
					: review?.commits.find((commit) => commit.sha === point.firstSeenSha)?.at;
			problems.push({
				key: point.resultId,
				placeId: item.placeId,
				practice: point.practiceName,
				item: overviewItem(scope.world, item),
				part: {
					label: `${point.path.split("/").at(-1) ?? point.path}:${point.line}`,
					at: `${point.path}#L${point.line}`,
				},
				foundAt: found ?? review?.outcome.recordedAt ?? item.createdAt,
			});
		}
	}
	return problems.sort((one, other) => other.foundAt.getTime() - one.foundAt.getTime());
}

/** The world has no key of a practice. Its name in the form of a key stands for it. */
const practiceKey = (name: string) =>
	name
		.toLowerCase()
		.replaceAll(/[^a-z0-9]+/gu, "-")
		.replaceAll(/^-|-$/gu, "");

/**
 * The review results by practice and place. Which practices have problems, where the open ones
 * gather and how many are closed come from the world's read. The read has no count for one
 * practice in one place, so each cell counts the open problems themselves. The world does not
 * say whether somebody fixed a problem, so no row has a count of fixed ones.
 */
function practicesOf(scope: Scope): OverviewPractices | undefined {
	const { world } = scope;
	const withOpen = new Set<string>();
	const openIn = new Map<string, number>();
	for (const read of scope.reads) {
		const results = reviewResults(world, read);
		for (const practice of results.byPractice) {
			if (practice.openProblems > 0) {
				withOpen.add(practice.practiceName);
			}
		}
		for (const place of results.byPlace) {
			openIn.set(place.placeId, (openIn.get(place.placeId) ?? 0) + place.openProblems);
		}
	}
	if (withOpen.size === 0) {
		return undefined;
	}
	// The few places with the most open problems become columns, in the order of the world.
	const most = new Set(
		[...openIn]
			.filter(([, open]) => open > 0)
			.sort((one, other) => other[1] - one[1])
			.slice(0, PRACTICE_PLACES)
			.map(([placeId]) => placeId),
	);
	const problems = openProblems(scope);
	const opened = scope.items.filter(
		(item) =>
			isChange(item) &&
			item.createdAt.getTime() >= scope.from &&
			item.createdAt.getTime() < scope.now,
	);
	const [tool, ...others] = new Set(opened.map((item) => item.tool));
	const oneTool = others.length === 0 ? tool : undefined;
	const columns = world.places.filter((place) => most.has(place.id));
	return {
		places: columns.map((place) => ({ key: place.id, reference: placeReference(place) })),
		other: columns.every((place) => place.tool === "GITLAB")
			? "Other projects"
			: "Other repositories",
		rows: [...withOpen]
			.sort((one, other) => one.localeCompare(other))
			.map((name) => {
				const mine = problems.filter((problem) => problem.practice === name);
				const open: Record<string, number> = {};
				for (const problem of mine.filter((entry) => most.has(entry.placeId))) {
					open[problem.placeId] = (open[problem.placeId] ?? 0) + 1;
				}
				return {
					key: practiceKey(name),
					name,
					open,
					elsewhere: mine.filter((problem) => !most.has(problem.placeId)).length,
				};
			}),
		newest: problems.slice(0, NEWEST_PROBLEMS).map(({ placeId: _placeId, ...problem }) => problem),
		// One count holds one tool's requests. Two tools would be a sum, so they give none.
		reviewed:
			opened.length === 0 || oneTool === undefined
				? undefined
				: {
						count: opened.filter((item) => practiceReview(world, item) !== undefined).length,
						of: opened.length,
						noun: oneTool === "GITLAB" ? MERGE_REQUEST : PULL_REQUEST,
					},
	};
}

// Code reviews

/**
 * For each tool with requests: how many of the requests that merged in the period a person other
 * than the author reviewed, and how the reviewing of the period spreads over the people who did
 * it. One person who reviewed one request counts once. A review of a bot is none. It keeps no name.
 */
function reviewingOf(scope: Scope): OverviewReviewing[] {
	return CHANGE_TOOLS.flatMap((tool): OverviewReviewing[] => {
		const changes = scope.items.filter((item) => item.tool === tool && isChange(item));
		const query = queryOf(scope, `kind=${CHANGE_KIND[tool]}&state=merged&${inPeriod(scope)}`);
		const merged = {
			count: 0,
			query,
			byPeople: { count: 0, query: `${query}&measure=first-review` },
		};
		const byReviewer = new Map<number, number>();
		// How few people did half of it needs every reviewer. One without a name leaves no answer.
		let allNamed = true;
		for (const item of changes) {
			const reviewedBy = new Set<number | undefined>();
			let byPeople = false;
			for (const event of eventsOf(scope.world, item.id)) {
				const { actorId } = event;
				if (
					event.kind.startsWith("REVIEW_") &&
					!byTheAuthor(item, actorId) &&
					byAPerson(scope, actorId)
				) {
					byPeople = true;
					const at = event.at.getTime();
					if (at >= scope.from && at < scope.now) {
						reviewedBy.add(actorId);
					}
				}
			}
			for (const actorId of reviewedBy) {
				if (actorId === undefined) {
					allNamed = false;
				} else {
					byReviewer.set(actorId, (byReviewer.get(actorId) ?? 0) + 1);
				}
			}
			if (mergedBetween(item, scope.from, scope.now)) {
				merged.count += 1;
				merged.byPeople.count += byPeople ? 1 : 0;
			}
		}
		if (changes.length === 0 || (merged.count === 0 && byReviewer.size === 0 && allNamed)) {
			return [];
		}
		const shares = [...byReviewer.values()].sort((first, second) => second - first);
		let all = 0;
		for (const share of shares) {
			all += share;
		}
		// How few people did half of it: the largest shares first, until half is reached.
		let halfBy = 0;
		let given = 0;
		for (const share of shares) {
			if (given * 2 >= all) {
				break;
			}
			given += share;
			halfBy += 1;
		}
		return [
			{
				key: CHANGES[tool].key,
				provider: tool,
				noun: CHANGES[tool].noun,
				merged,
				distribution:
					allNamed && shares.length > 0 ? { reviewers: shares.length, halfBy } : undefined,
			},
		];
	});
}

// Contributions

const OPENED = new Set(["PULL_REQUEST_OPENED", "ISSUE_OPENED"]);

/**
 * The contributions of people, oldest first: each request and each issue that somebody opened, and
 * each request that somebody reviewed, once for that person. A comment and a merge are none. On
 * GitLab the review that counts is the approval. Messages, documents and boards are no contributions.
 */
function contributionsOf(scope: Scope): WorldEvent[] {
	const reviewed = new Set<string>();
	return scope.events.filter((event) => {
		const { actorId } = event;
		const item = scope.itemById.get(event.itemId);
		if (item === undefined || !byAPerson(scope, actorId)) {
			return false;
		}
		if (OPENED.has(event.kind)) {
			return true;
		}
		const review =
			item.tool === "GITLAB" ? event.kind === "REVIEW_APPROVED" : event.kind.startsWith("REVIEW_");
		const key = `${event.itemId}:${actorId ?? ""}`;
		if (!review || byTheAuthor(item, actorId) || reviewed.has(key)) {
			return false;
		}
		reviewed.add(key);
		return true;
	});
}

/**
 * The people whose first recorded contribution in the scope falls in the period, latest first.
 * Work that the reader may not open names nobody.
 */
function newcomersOf(
	scope: Scope,
	contributions: readonly WorldEvent[],
): WorkOverviewData["newcomers"] {
	const { world, now } = scope;
	// The first recorded one: the history of the world starts with its first week.
	const first = new Map<number, WorldEvent>();
	for (const event of contributions) {
		const { actorId } = event;
		if (
			actorId !== undefined &&
			!first.has(actorId) &&
			scope.itemById.get(event.itemId)?.readable === true
		) {
			first.set(actorId, event);
		}
	}
	const rows: OverviewNewcomer[] = [];
	const yearStart = Date.UTC(new Date(now).getUTCFullYear(), 0, 1);
	let thisYear = 0;
	for (const [personId, event] of first) {
		const item = scope.itemById.get(event.itemId);
		if (event.at.getTime() >= yearStart) {
			thisYear += 1;
		}
		if (item !== undefined && event.at.getTime() >= scope.from) {
			rows.push({
				person: userInfo(world, personId, item.tool),
				first: overviewItem(world, item),
				at: event.at,
			});
		}
	}
	if (rows.length === 0) {
		return undefined;
	}
	rows.sort((one, other) => other.at.getTime() - one.at.getTime());
	return {
		rows,
		// A history that starts inside the year supports "first recorded" and no count of the year.
		total: world.from.getTime() <= yearStart ? { count: thisYear, period: "this year" } : undefined,
	};
}

// The year and the releases

interface Release {
	key: string;
	/** The place that released, as the world names it. */
	placeId: string;
	tag: string;
	at: Date;
	isPrerelease: boolean;
	changes: number;
}

/** The releases of the scope, newest first. The one place that reads them from the world. */
function releasesOf(scope: Scope): Release[] {
	const releases = scope.reads.flatMap((read) =>
		releasesIn(scope.world, read).map((release): Release => {
			const { reference } = release.repository;
			const placeId = isVisibleReference(reference) ? reference.id : "";
			return {
				key: `${placeId}@${release.tag}`,
				placeId,
				tag: release.tag,
				at: release.publishedAt,
				isPrerelease: release.isPrerelease,
				changes: release.work.length,
			};
		}),
	);
	return releases.sort((one, other) => other.at.getTime() - one.at.getTime());
}

/** A tag names a release only inside its repository: beside the tags of another one it needs the name. */
function releaseLabels(scope: Scope, releases: readonly Release[]): (release: Release) => string {
	const several = new Set(releases.map((release) => release.placeId)).size > 1;
	return (release) =>
		several
			? `${scope.world.places.find((place) => place.id === release.placeId)?.name ?? ""} ${release.tag}`.trim()
			: release.tag;
}

/** One calendar of contributions for each tool that has them. A contribution counts in one tool only. */
function yearsOf(
	scope: Scope,
	contributions: readonly WorldEvent[],
	releases: readonly Release[],
): WorkOverviewData["years"] {
	const { world } = scope;
	const tools: OverviewYear[] = [];
	for (const tool of CHANGE_TOOLS) {
		const counts = new Map<number, number>();
		for (const event of contributions) {
			if (event.at >= world.from && scope.itemById.get(event.itemId)?.tool === tool) {
				const day = utcDay(event.at.getTime());
				counts.set(day, (counts.get(day) ?? 0) + 1);
			}
		}
		if (counts.size === 0) {
			continue;
		}
		const released = releases.filter(
			(release) =>
				!release.isPrerelease &&
				world.places.find((place) => place.id === release.placeId)?.tool === tool,
		);
		const label = releaseLabels(scope, released);
		tools.push({
			key: tool.toLowerCase(),
			provider: tool,
			span: { from: world.from, to: world.now },
			noun: { one: "contribution", many: "contributions" },
			days: [...counts].map(([day, count]) => ({ day: new Date(day), count })),
			marks: released.map((release) => ({
				key: release.key,
				label: label(release),
				day: new Date(utcDay(release.at.getTime())),
			})),
		});
	}
	return tools.length === 0
		? undefined
		: {
				tools,
			};
}

function releaseLineOf(scope: Scope, releases: readonly Release[]): OverviewReleases | undefined {
	const { world } = scope;
	const latest = releases[0];
	if (latest === undefined) {
		return undefined;
	}
	const label = releaseLabels(scope, releases);
	const oneRepository = releases.every((release) => release.placeId === latest.placeId);
	const tool = scope.items.find((item) => item.placeId === latest.placeId)?.tool;
	return {
		span: { from: world.from, to: world.now },
		milestones: releases.map((release) => ({
			key: release.key,
			label: label(release),
			at: release.at,
			minor: release.isPrerelease,
			detail: plural(release.changes, PULL_REQUEST),
		})),
		// "Merged since the last release" is a fact of one repository. Two repositories have two.
		next: oneRepository
			? {
					count: scope.items.filter(
						(item) =>
							item.placeId === latest.placeId &&
							mergedBetween(item, latest.at.getTime() + 1, scope.now + 1),
					).length,
					noun: tool === "GITLAB" ? MERGE_REQUEST : PULL_REQUEST,
					since: latest.tag,
					query: `kind=${CHANGE_KIND[tool === "GITLAB" ? "GITLAB" : "GITHUB"]}&state=merged&release=unreleased&place=${latest.placeId}`,
				}
			: undefined,
	};
}

/** Everything that the overview of the workspace, or of one place, shows to the reader of the world. */
export function worldOverview(world: World, options: WorldOverviewOptions = {}): WorkOverviewData {
	const { placeId, days = 30 } = options;
	const scope = scopeOf(world, placeId, days);
	const openWork = openWorkOf(scope);
	const flows = CHANGE_TOOLS.map((tool) => flowOf(scope, tool)).filter(
		(flow) => flow !== undefined,
	);
	const measures = MEASURES.filter((measure) =>
		scope.items.some((item) => item.tool === measure.tool && item.kind === measure.kind),
	).map((measure) => measureOf(scope, measure));
	const places = placeTablesOf(scope);
	const contributions = contributionsOf(scope);
	const releases = releasesOf(scope);
	return {
		period: {
			label: `Last ${days} days`,
			previous: `Previous ${days} days`,
			span: { from: new Date(scope.from), to: world.now },
		},
		coverage: coverageOf(scope),
		attention: attentionOf(scope),
		since: sinceOf(scope),
		waitingForReview: waitingForReviewOf(scope, openWork),
		openWork: openWork.length > 0 ? openWork : undefined,
		practices: practicesOf(scope),
		flows: flows.length > 0 ? flows : undefined,
		measures: measures.length > 0 ? measures : undefined,
		reviewing: reviewingOf(scope),
		newcomers: newcomersOf(scope, contributions),
		releases: releaseLineOf(scope, releases),
		years: yearsOf(scope, contributions, releases),
		places: places.length > 0 ? places : undefined,
	};
}
