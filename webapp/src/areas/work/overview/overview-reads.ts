import type {
	ActivityKind,
	ActivityPeople,
	ActivitySourcePeople,
	ProviderReference,
	SourceActivitySummary,
} from "@/api/types.gen";
import { ITEM_KIND } from "@/lib/item-kinds";
import { isVisibleReference } from "@/lib/item-reference";

import type {
	OverviewCoverage,
	OverviewMeasure,
	OverviewNewcomer,
	OverviewFlow,
	OverviewOpenWork,
	OverviewYear,
	WorkOverviewData,
} from "./work-overview";

export interface OverviewReads {
	/** The period as the page says it: "Last 30 days" and "Previous 30 days". */
	period: { label: string; previous: string };
	/** The people read of the same period: `getActivityPeopleOptions`. */
	people?: ActivityPeople;
	/**
	 * The counts per tool and day of the same period: `getSourceActivitySummaryOptions`. The read
	 * counts only what is outside code repositories, so a scope with only code has none.
	 */
	summary?: SourceActivitySummary;
	/** The same read for the last year, `range=1y`: the calendar of each tool. */
	year?: SourceActivitySummary;
	/** A count's name in its tool's words, "Issues closed". A kind that its tool does not name has no row. */
	activityLabel: (provider: string, kind: string) => string | undefined;
	/**
	 * The read of each code tool by connection, `getActivityBySourceOptions` or the reader's own
	 * `getOwnActivityBySourceOptions`, or the one read of the tool that the page is narrowed to.
	 * Its days give the requests merged and opened, the reviews and the issues closed.
	 */
	sources?: readonly {
		provider: string;
		people: Pick<ActivityPeople, "from" | "to" | "actionSeries">;
	}[];
	/**
	 * A type of work as its tool names it, with the states that the tool has for it: "Pull
	 * requests", "Merge requests"; "Reviews", "Approvals". The registry of the tools has it.
	 */
	workType?: (
		provider: string,
		kind: string,
	) => { label: string; states: readonly string[] } | undefined;
	/** The open requests of each type by status, as the count by status gives them. */
	openWork?: readonly OverviewOpenWork[];
	/** The time to merge of each type, as the read of the durations gives it. */
	flows?: readonly OverviewFlow[];
}

const DAY_MS = 24 * 3_600_000;

/**
 * The counts of the sources that the selection reads now. A read keeps its answer while its
 * address stays, so the answer can hold a source that left the workspace. The key of the source
 * decides, not the tool: a second source of the same tool does not stand in for the one that left.
 */
export function countsOfSources(
	summary: SourceActivitySummary | undefined,
	sources: readonly string[],
): SourceActivitySummary | undefined {
	if (summary === undefined) {
		return undefined;
	}
	const read = new Set(sources);
	const ofSources = (period: SourceActivitySummary["current"]) => ({
		...period,
		counts: period.counts.filter(({ origin }) => read.has(origin.sourceKey)),
	});
	return {
		current: ofSources(summary.current),
		previous: summary.previous && ofSources(summary.previous),
	};
}

/**
 * The answers by source of the sources that the selection reads now, as `countsOfSources` keeps
 * the counts. A source that the reader may not see has no key, so it has no part.
 */
export function groupsOfSources<T extends { source: ProviderReference }>(
	groups: readonly T[],
	sources: readonly string[],
): T[] {
	const read = new Set(sources);
	return groups.filter(
		({ source }) => isVisibleReference(source) && read.has(source.origin.sourceKey),
	);
}

/** What the numbers rest on, where the people read says that the history is not complete. */
export function coverageOf(people: ActivityPeople): OverviewCoverage | undefined {
	const { completeRepositories, totalRepositories, since } = people.coverage;
	const missing = totalRepositories - completeRepositories;
	const late = since !== undefined && since > people.from ? since : undefined;
	if (missing <= 0 && late === undefined) {
		return undefined;
	}
	return {
		since: late,
		incomplete:
			missing > 0
				? {
						count: missing,
						of: totalRepositories,
						noun: { one: "repository", many: "repositories" },
					}
				: undefined,
	};
}

/**
 * People whose first recorded contribution falls in the period. The read names the day and not
 * the contribution. Automation is never a new contributor.
 */
export function newcomersOf(people: ActivityPeople): OverviewNewcomer[] {
	const first = new Set(people.highlights.firstContributors);
	const rows: OverviewNewcomer[] = [];
	for (const row of people.people) {
		if (
			row.kind === "PERSON" &&
			first.has(row.person.id) &&
			row.firstContributionAt !== undefined
		) {
			rows.push({ person: row.person, at: row.firstContributionAt });
		}
	}
	return rows.sort((a, b) => b.at.getTime() - a.at.getTime());
}

/** The start of every UTC day of a period, oldest first. */
function daysOf(from: Date, to: Date): number[] {
	const starts: number[] = [];
	for (
		let start = Date.UTC(from.getUTCFullYear(), from.getUTCMonth(), from.getUTCDate());
		start < to.getTime();
		start += DAY_MS
	) {
		starts.push(start);
	}
	return starts;
}

/** What the card of a code tool counts, first to last. */
const CODE_COUNTS = [
	{ key: "PULL_REQUEST_MERGED", kind: ITEM_KIND.pullRequest, verb: "merged" },
	{ key: "PULL_REQUEST_OPENED", kind: ITEM_KIND.pullRequest, verb: "opened" },
	{ key: "REVIEWS", kind: ITEM_KIND.pullRequestReview, verb: undefined },
	{ key: "ISSUE_CLOSED", kind: ITEM_KIND.issue, verb: "closed" },
] as const;

/** The review decisions that the days of the read count, by the state of a review in its tool. */
const REVIEW_ACTIONS = new Map<string, ActivityKind>([
	["APPROVED", "REVIEW_APPROVED"],
	["CHANGES_REQUESTED", "REVIEW_CHANGES_REQUESTED"],
	["COMMENTED", "REVIEW_COMMENTED"],
]);

/** The reads of the people by source as the overview takes them. A source that the reader may not see has no part. */
export function sourcesOf(
	groups: readonly ActivitySourcePeople[],
): NonNullable<OverviewReads["sources"]> {
	return groups.flatMap(({ source, people }) =>
		isVisibleReference(source) ? [{ provider: source.origin.provider, people }] : [],
	);
}

/**
 * What each code tool did per day, in the tool's own words and in this order: its requests merged
 * and opened, its reviews, its issues closed. The reviews are the decisions that the tool has as a
 * state of a review. A tool counts over all its sources: two organizations of one tool are one
 * row. The read of the people has no count of the period before and no filter for a list, so
 * these rows have neither. A type that the tool does not name has no row.
 */
export function codeMeasuresOf(
	sources: NonNullable<OverviewReads["sources"]>,
	workType: NonNullable<OverviewReads["workType"]>,
): OverviewMeasure[] {
	const tools = [...new Set(sources.map(({ provider }) => provider))];
	return tools.flatMap((provider) => {
		const reads = sources.filter((source) => source.provider === provider);
		const [first] = reads;
		if (first === undefined) {
			return [];
		}
		const counts = CODE_COUNTS.flatMap(({ key, kind, verb }) => {
			const type = workType(provider, kind);
			if (type === undefined) {
				return [];
			}
			const actions: readonly ActivityKind[] =
				key === "REVIEWS" ? type.states.flatMap((state) => REVIEW_ACTIONS.get(state) ?? []) : [key];
			return [
				{ key, kind, label: verb === undefined ? type.label : `${type.label} ${verb}`, actions },
			];
		});
		const starts = daysOf(first.people.from, first.people.to);
		return counts.map(({ key, kind, label, actions }) => {
			const byDay = new Map<number, number>();
			for (const { people } of reads) {
				for (const day of people.actionSeries.days) {
					const done = day.actions
						.filter((action) => actions.includes(action.kind))
						.reduce((sum, { count }) => sum + count, 0);
					byDay.set(day.start.getTime(), (byDay.get(day.start.getTime()) ?? 0) + done);
				}
			}
			const buckets = starts.map((start) => ({ start, count: byDay.get(start) ?? 0 }));
			return {
				key: `${provider}:${key}`,
				provider,
				kind,
				label,
				total: buckets.reduce((sum, { count }) => sum + count, 0),
				bucket: "DAY" as const,
				buckets,
			};
		});
	});
}

/** One row per count of one tool, with the same count of the previous period. Tools never add up. */
export function measuresOf(
	summary: SourceActivitySummary,
	activityLabel: OverviewReads["activityLabel"],
): OverviewMeasure[] {
	const measures = new Map<string, OverviewMeasure>();
	const from = summary.current.from.toISOString().slice(0, 10);
	const to = summary.current.to.toISOString().slice(0, 10);
	for (const row of [...summary.current.counts, ...(summary.previous?.counts ?? [])]) {
		const { provider } = row.origin;
		const key = `${provider}:${row.kind}`;
		const label = activityLabel(provider, row.kind);
		if (label !== undefined && !measures.has(key)) {
			measures.set(key, {
				key,
				provider,
				kind: row.kind,
				label,
				total: 0,
				previous: summary.previous === undefined ? undefined : 0,
				bucket: "DAY",
				buckets: [],
				query: `tool=${provider.toLowerCase()}&activity=${row.kind}&from=${from}&to=${to}`,
			});
		}
	}
	const days = new Map<string, Map<number, number>>();
	for (const row of summary.current.counts) {
		const key = `${row.origin.provider}:${row.kind}`;
		const measure = measures.get(key);
		if (measure !== undefined) {
			measure.total += row.count;
			const byDay = days.get(key) ?? new Map<number, number>();
			byDay.set(row.day.getTime(), (byDay.get(row.day.getTime()) ?? 0) + row.count);
			days.set(key, byDay);
		}
	}
	for (const row of summary.previous?.counts ?? []) {
		const measure = measures.get(`${row.origin.provider}:${row.kind}`);
		if (measure !== undefined) {
			measure.previous = (measure.previous ?? 0) + row.count;
		}
	}
	const starts = daysOf(summary.current.from, summary.current.to);
	// A day without a count is a day with none: the shape of the period needs its empty days.
	return [...measures.values()].map((measure) => ({
		...measure,
		buckets: starts.map((start) => ({ start, count: days.get(measure.key)?.get(start) ?? 0 })),
	}));
}

/**
 * One calendar per tool: every action that the tool names, by day. A tool with no action in the
 * year has no calendar, and two tools never share one.
 */
export function yearsOf(
	year: SourceActivitySummary,
	activityLabel: OverviewReads["activityLabel"],
): OverviewYear[] {
	const tools = new Map<string, Map<number, number>>();
	for (const row of year.current.counts) {
		const { provider } = row.origin;
		if (row.count > 0 && activityLabel(provider, row.kind) !== undefined) {
			const days = tools.get(provider) ?? new Map<number, number>();
			days.set(row.day.getTime(), (days.get(row.day.getTime()) ?? 0) + row.count);
			tools.set(provider, days);
		}
	}
	return [...tools].map(([provider, days]) => ({
		key: provider.toLowerCase(),
		provider,
		span: { from: year.current.from, to: year.current.to },
		noun: { one: "contribution", many: "contributions" },
		days: [...days].map(([day, count]) => ({ day: new Date(day), count })),
		marks: [],
	}));
}

/**
 * The overview that today's reads can fill: how complete the history is, new contributors, the
 * counts per tool, the open requests by lane and the year of each tool. A block that no read gives is
 * left out, so the page shows nothing for it.
 */
export function overviewFromReads({
	period,
	people,
	summary,
	year,
	activityLabel,
	sources,
	workType,
	openWork,
	flows,
}: OverviewReads): WorkOverviewData {
	const newcomers = people === undefined ? [] : newcomersOf(people);
	const measures = [
		...(workType === undefined ? [] : codeMeasuresOf(sources ?? [], workType)),
		...(summary === undefined ? [] : measuresOf(summary, activityLabel)),
	];
	const years = year === undefined ? [] : yearsOf(year, activityLabel);
	const counted = summary?.current ?? people;
	return {
		period: {
			...period,
			span: counted === undefined ? undefined : { from: counted.from, to: counted.to },
		},
		coverage: people === undefined ? undefined : coverageOf(people),
		newcomers: newcomers.length > 0 ? { rows: newcomers } : undefined,
		openWork: openWork !== undefined && openWork.length > 0 ? openWork : undefined,
		flows: flows !== undefined && flows.length > 0 ? flows : undefined,
		measures: measures.length > 0 ? measures : undefined,
		years: years.length > 0 ? { tools: years } : undefined,
	};
}
