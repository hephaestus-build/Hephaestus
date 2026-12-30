import { MIN_FOR_MEDIAN } from "@/components/patterns/metrics/age-scale";

import type {
	WorkCountGroup,
	WorkCounts,
	WorkDurationGroup,
	WorkDurations,
	WorkItemPage,
} from "@/areas/work/work-reads";
import type {
	Noun,
	OverviewAttention,
	OverviewFlow,
	OverviewLane,
	OverviewLaneItem,
	OverviewOpenWork,
	OverviewReviewing,
	OverviewWaitingForReview,
	ReviewSectionTitles,
} from "./work-overview";

const DAY_MS = 24 * 3_600_000;
/** The counts read gives at most this many groups, largest first. An answer that long may be cut. */
const MAX_GROUPS = 500;

const startOf = (day: string) => Date.parse(`${day}T00:00:00Z`);

/**
 * The Monday of each week that a period of days touches, oldest first, as the counts read names a
 * week. `to` is the first day after the period, so the last entry is the week of the day before it.
 */
function mondaysOf(from: string | undefined, to: string | undefined): string[] {
	if (from === undefined || to === undefined) {
		return [];
	}
	const first = startOf(from);
	const last = startOf(to) - DAY_MS;
	const mondays: string[] = [];
	for (
		let week = first - ((new Date(first).getUTCDay() + 6) % 7) * DAY_MS;
		week <= last;
		week += 7 * DAY_MS
	) {
		mondays.push(new Date(week).toISOString().slice(0, 10));
	}
	return mondays;
}

export interface AttentionCounts {
	/** `kind=scm.pull_request&waits=review&waitsFor=me&by=tool` */
	reviewRequests: WorkCounts;
	/** `kind=scm.pull_request&waits=author&person=me&role=author&by=tool` */
	changesRequested: WorkCounts;
	/** `kind=scm.pull_request&waits=checks&person=me&role=author&by=tool` */
	failedChecks: WorkCounts;
}

/**
 * What waits for the reader, one entry per section and tool, because two tools never add up. The
 * title is the tool's own, the count's own query is the link, and `oldest` is the earliest
 * opening. A section with nothing and a tool that declares no review sections have no entry.
 */
export function attentionFromCounts(
	{ reviewRequests, changesRequested, failedChecks }: AttentionCounts,
	reviewSections: (provider: string) => ReviewSectionTitles | undefined,
): OverviewAttention[] {
	const sections = [
		{ key: "requests", counts: reviewRequests },
		{ key: "changes", counts: changesRequested },
		{ key: "failed", counts: failedChecks },
	] as const;
	const entries: OverviewAttention[] = [];
	for (const section of sections) {
		for (const { by, count, oldest } of section.counts.groups) {
			// The contract names a tool by its code in capitals, whatever case the read writes.
			const provider = by.tool?.toUpperCase();
			const titles = provider === undefined ? undefined : reviewSections(provider);
			if (provider !== undefined && titles !== undefined && count.count > 0) {
				entries.push({
					key: `${section.key}-${provider}`,
					label: titles[section.key],
					count: count.count,
					oldest,
					provider,
					kind: "scm.pull_request",
					query: count.query,
				});
			}
		}
	}
	return entries;
}

/** The rows of a page as the items of a lane. A row without its opening has no place on the axis. */
function laneItemsOf(page: WorkItemPage | undefined): OverviewLaneItem[] {
	const items: OverviewLaneItem[] = [];
	for (const { id, reference, openedAt } of page?.content ?? []) {
		if (openedAt !== undefined) {
			const name = [reference.nativeLabel, reference.title]
				.filter((part) => part !== undefined)
				.join(" ");
			items.push({
				key: id,
				label: name === "" ? reference.noun.one : name,
				since: openedAt,
				reference,
			});
		}
	}
	return items;
}

export interface WaitingForReviewReads {
	/** `kind=scm.pull_request&waits=review&by=tool` */
	counts: WorkCounts;
	/** The first rows of each tool by its code in capitals, oldest opening first: `tool=…&kind=scm.pull_request&waits=review&sort=openedAt&size=50`. */
	pages: Readonly<Partial<Record<string, WorkItemPage>>>;
	/** A tool's own word for its requests: "Pull requests", "Merge requests". A tool without one has no lane. */
	title: (provider: string) => string | undefined;
}

/**
 * The open requests that wait for a review, one lane per tool, because two tools never add up. A
 * lane holds as many as its group counts, also when its page gave fewer rows. The total's own
 * query is the list of all of them. Without a request that waits there is no block.
 */
export function waitingForReviewFromCounts({
	counts,
	pages,
	title,
}: WaitingForReviewReads): OverviewWaitingForReview | undefined {
	const lanes: OverviewLane[] = [];
	for (const { by, count } of counts.groups) {
		const provider = by.tool?.toUpperCase();
		const label = provider === undefined ? undefined : title(provider);
		if (provider !== undefined && label !== undefined && count.count > 0) {
			lanes.push({
				key: provider,
				label,
				provider,
				items: laneItemsOf(pages[provider]),
				count: count.count,
				query: count.query,
			});
		}
	}
	return lanes.length === 0 ? undefined : { lanes, axis: "Open for", query: counts.total.query };
}

export interface OpenWorkReads {
	key: string;
	/** "Open pull requests", "Open merge requests". */
	title: string;
	provider: string;
	/** `tool=…&kind=scm.pull_request&by=lane` */
	lanes: WorkCounts;
	/** The first rows of each lane by its key, oldest opening first: `…&lane=<key>&sort=openedAt&size=50`. */
	pages: Readonly<Partial<Record<string, WorkItemPage>>>;
	/** The tool's own words for the lane of failed checks: "Checks failing", "Pipeline failed". */
	failedChecksLabel: string;
	/** The name of the lane of requests that wait for nobody. */
	noneLabel: string;
}

/**
 * The open requests of one tool by the one thing each waits for. A lane holds as many as its
 * group counts, also when its page gave fewer rows. A lane with nothing is left out, and a tool
 * with nothing open keeps its entry with no lane.
 */
export function openWorkFromLanes({
	key,
	title,
	provider,
	lanes,
	pages,
	failedChecksLabel,
	noneLabel,
}: OpenWorkReads): OverviewOpenWork {
	const groups = new Map(lanes.groups.map((group) => [group.by.lane, group]));
	const order: [lane: string, label: string][] = [
		["review", "Review requested"],
		["changes", "Changes requested"],
		["merge", "Approved"],
		["failed", failedChecksLabel],
		["draft", "Draft"],
		["none", noneLabel],
	];
	const filled: OverviewLane[] = [];
	for (const [lane, label] of order) {
		const group = groups.get(lane);
		if (group === undefined || group.count.count === 0) {
			continue;
		}
		filled.push({
			key: lane,
			label,
			items: laneItemsOf(pages[lane]),
			count: group.count.count,
			query: group.count.query,
		});
	}
	return { key, title, provider, lanes: filled, axis: "Open for", query: lanes.total.query };
}

export interface FlowReads {
	key: string;
	/** What merges, as its tool names it: "Pull requests", "Merge requests". */
	title: string;
	noun: Noun;
	provider: string;
	/** The kind of thing, for its icon: `scm.pull_request`. */
	kind: string;
	/** `/work/durations?tool=…&measure=first-review` for the period, and for the period before. */
	firstReview: WorkDurations;
	firstReviewBefore?: WorkDurations;
	/** `/work/durations?tool=…&measure=merge` for the period, and for the period before. */
	merge: WorkDurations;
	mergeBefore?: WorkDurations;
	/** `/work/counts?tool=…&kind=scm.pull_request&by=stage` for the period. */
	stages: WorkCounts;
	/** `/work/counts?tool=…&kind=scm.pull_request&stage=merged&by=week` for the weeks of the trend. */
	weeks?: WorkCounts;
}

/** The read gives seconds, the contract takes milliseconds. Too few durations have no median. */
function typicalOf(group: WorkDurationGroup | undefined, before: WorkDurationGroup | undefined) {
	if (
		group === undefined ||
		group.n.count < MIN_FOR_MEDIAN ||
		group.median === undefined ||
		group.quartiles === undefined
	) {
		return;
	}
	const earlier =
		before === undefined || before.n.count < MIN_FOR_MEDIAN ? undefined : before.median;
	return {
		q1: group.quartiles.lower * 1000,
		median: group.median * 1000,
		q3: group.quartiles.upper * 1000,
		before: earlier === undefined ? undefined : earlier * 1000,
	};
}

/** The count of each week of the period of a `by=week` answer. A week without a group has none. */
function weeklyOf(mondays: readonly string[], groups: readonly WorkCountGroup[]): number[] {
	const counts = new Map(groups.map((group) => [group.by.week, group.count.count]));
	return mondays.map((monday) => counts.get(monday) ?? 0);
}

const STAGES = [
	["opened", "Opened"],
	["review", "In review"],
	["merged", "Merged"],
] as const;

/**
 * How the requests of one tool move in the period: how many were opened, were in review and
 * merged, how long the first review and the merge took, and the merges per week. Each duration
 * keeps its own number of requests, so the step never claims the set of the merge. Without a
 * count of the merged requests there is no flow.
 */
export function flowFromReads({
	firstReview,
	firstReviewBefore,
	merge,
	mergeBefore,
	stages,
	weeks,
	...words
}: FlowReads): OverviewFlow | undefined {
	const byStage = new Map(stages.groups.map((group) => [group.by.stage, group.count]));
	const merged = byStage.get("merged");
	if (merged === undefined) {
		return undefined;
	}
	const step = firstReview.groups[0];
	const mondays = mondaysOf(weeks?.from, weeks?.to);
	return {
		...words,
		merged: { count: merged.count, before: merged.before?.count, query: merged.query },
		total: typicalOf(merge.groups[0], mergeBefore?.groups[0]),
		steps: [
			{
				key: "first-review",
				label: "Time to first review",
				count: step?.n.count ?? 0,
				typical: typicalOf(step, firstReviewBefore?.groups[0]),
				query: step?.n.query,
			},
		],
		weeks:
			weeks === undefined || mondays.length === 0 ? undefined : weeklyOf(mondays, weeks.groups),
		stages: STAGES.flatMap(([key, label]) => {
			const count = byStage.get(key);
			return count === undefined
				? []
				: [{ key, label, count: count.count, before: count.before?.count, query: count.query }];
		}),
	};
}

export interface ReviewingReads {
	key: string;
	provider: string;
	noun: Noun;
	/** `tool=…&kind=scm.pull_request&stage=merged` for the period: its total. */
	merged: WorkCounts;
	/** The same with `&measure=first-review`: the merged requests that a person other than the author reviewed. */
	byPeople: WorkCounts;
	/** `tool=…&kind=scm.pull_request&role=reviewed&by=person` for the period: one group per reviewer. */
	reviewers: WorkCounts;
}

/**
 * The code reviews of one tool: how many merged requests a person reviewed, how many people
 * reviewed, and how few of them did at least half of it. It reads the size of each reviewer's
 * group and never whose it is. A period with no merge and no reviewer has no entry.
 */
export function reviewingFromCounts({
	merged,
	byPeople,
	reviewers,
	...words
}: ReviewingReads): OverviewReviewing | undefined {
	const shares = reviewers.groups
		.map((group) => group.count.count)
		.filter((count) => count > 0)
		.sort((one, other) => other - one);
	if (merged.total.count === 0 && shares.length === 0) {
		return undefined;
	}
	let all = 0;
	for (const share of shares) {
		all += share;
	}
	// The largest shares first, until they hold half of all.
	let halfBy = 0;
	let given = 0;
	for (const share of shares) {
		if (given * 2 >= all) {
			break;
		}
		given += share;
		halfBy += 1;
	}
	return {
		...words,
		merged: {
			count: merged.total.count,
			query: merged.total.query,
			byPeople: { count: byPeople.total.count, query: byPeople.total.query },
		},
		// An answer that may be cut does not say how many reviewers there are.
		distribution:
			shares.length === 0 || reviewers.groups.length >= MAX_GROUPS
				? undefined
				: { reviewers: shares.length, halfBy },
	};
}

export interface PlaceReads {
	/** `tool=…&stage=opened&by=place,week` for the weeks of the trend. */
	weeks: WorkCounts;
	/** `tool=…&state=open&by=place` */
	open: WorkCounts;
	/** `tool=…&waits=review&by=place` */
	reviewRequested: WorkCounts;
	/** `tool=…&by=place` for the period, without a stage: `latest` is the latest recorded change. */
	latest: WorkCounts;
}

/** The numbers of one row of a table of places. Its name and reference come from the places read. */
export interface OverviewPlaceNumbers {
	/** Activity per week, oldest first. The last week is the running one. */
	weeks: number[];
	open: number;
	reviewRequested: number;
	lastActivityAt?: Date;
}

/**
 * The numbers of the places of one tool by place key. A place that no answer names has no entry:
 * nothing was opened there in these weeks, nothing is open and nothing changed in the period.
 */
export function placeRowsFromCounts({
	weeks,
	open,
	reviewRequested,
	latest,
}: PlaceReads): Map<string, OverviewPlaceNumbers> {
	const mondays = mondaysOf(weeks.from, weeks.to);
	const weekAt = new Map(mondays.map((monday, index) => [monday, index]));
	const rows = new Map<string, OverviewPlaceNumbers>();
	const rowOf = (place: string) => {
		const row = rows.get(place) ?? { weeks: mondays.map(() => 0), open: 0, reviewRequested: 0 };
		rows.set(place, row);
		return row;
	};
	for (const { by, count } of weeks.groups) {
		const at = by.week === undefined ? undefined : weekAt.get(by.week);
		if (by.place !== undefined && at !== undefined) {
			rowOf(by.place).weeks[at] = count.count;
		}
	}
	for (const { by, count } of open.groups) {
		if (by.place !== undefined) {
			rowOf(by.place).open = count.count;
		}
	}
	for (const { by, count } of reviewRequested.groups) {
		if (by.place !== undefined) {
			rowOf(by.place).reviewRequested = count.count;
		}
	}
	for (const { by, latest: at } of latest.groups) {
		if (by.place !== undefined) {
			rowOf(by.place).lastActivityAt = at;
		}
	}
	return rows;
}
