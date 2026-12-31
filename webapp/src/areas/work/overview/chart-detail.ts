import { ACTIVITY_RANGE_DEFS } from "@/areas/work/activity/activity-range";
import { CHART_PRESETS } from "@/areas/work/chart-level";
import { filtersOf, filterText, narrow, type WorkQuery } from "@/areas/work/work-address";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";

import type { ProviderReference, TimeBucketSize, UserInfo } from "@/api/types.gen";
import type { OverviewBlock } from "./overview-order";
import type {
	Noun,
	OverviewFlow,
	OverviewOpenWork,
	OverviewReviewing,
	OverviewYear,
	WorkOverviewData,
} from "./work-overview";

/**
 * The periods that the detail of a chart offers, in the words of the period control of the page.
 * It starts with the period of the page. The page has no week, so the week has its word here.
 */
export const CHART_PERIODS = [
	{ value: "week", label: "7 days" },
	{ value: "month", label: ACTIVITY_RANGE_DEFS[CHART_PRESETS.month].shortLabel },
	{ value: "quarter", label: ACTIVITY_RANGE_DEFS[CHART_PRESETS.quarter].shortLabel },
	{ value: "year", label: ACTIVITY_RANGE_DEFS[CHART_PRESETS.year].shortLabel },
] as const;

export type ChartPeriod = (typeof CHART_PERIODS)[number]["value"];

/** One bar: one day, week or month of one count. */
export interface ChartBucket {
	/** Its start, in milliseconds. */
	start: number;
	/** `null` is a count that the server withholds. */
	count: number | null;
	/** What narrows the detail to this bar. */
	patch: WorkQuery;
}

/** One count of one tool over the period. Two series never add up. */
export interface ChartSeries {
	key: string;
	provider: string;
	kind: string;
	/** "Issues closed", "Messages". */
	label: string;
	total: number;
	/** The same count in the period before. */
	previous?: number;
	bucket: TimeBucketSize;
	buckets: readonly ChartBucket[];
	/** What narrows the detail to this series. Left out where the detail holds only this one. */
	patch?: WorkQuery;
}

/** The chart of the card, large. Each form is one of the pictures of the overview. */
export type ChartDetailChart =
	| { form: "bars"; series: readonly ChartSeries[] }
	| { form: "lanes"; types: readonly OverviewOpenWork[] }
	| { form: "steps"; flows: readonly OverviewFlow[] }
	| { form: "share"; reviewing: readonly OverviewReviewing[] }
	| { form: "calendar"; years: readonly OverviewYear[] };

interface BreakdownRow {
	key: string;
	count?: number;
	noun?: Noun;
	/** The count per week, oldest first. */
	weeks?: readonly number[];
	/** What narrows the detail to this row. */
	patch: WorkQuery;
}

/**
 * The data of the chart by one other cut. The rows of people stand in the order of their names,
 * never in the order of a number.
 */
export type ChartBreakdown =
	| { by: "place"; rows: readonly (BreakdownRow & { reference: ProviderReference })[] }
	| { by: "person"; rows: readonly (BreakdownRow & { person: UserInfo })[] }
	| {
			by: "type";
			rows: readonly (BreakdownRow & { label: string; provider: string; kind: string })[];
	  };

/** Everything that the detail of one chart shows. A part without data is left out. */
export interface ChartDetailData {
	period: WorkOverviewData["period"];
	chart?: ChartDetailChart;
	breakdowns?: readonly ChartBreakdown[];
	/** The tools that the numbers come from. */
	sources?: readonly ChartSource[];
}

/** One tool that the numbers of a chart come from, with its places in its own words. */
export interface ChartSource {
	provider: string;
	/** How many places of each kind the tool holds here: 12 repositories, 3 teams. */
	places?: readonly { count: number; noun: Noun }[];
	/** When its data was last updated. Left out where no read says it. */
	updatedAt?: Date;
}

export interface ChartDetailTarget {
	chart: OverviewBlock;
	/** The filters of the drawer: empty for the card, one step further for a mark. */
	query: WorkQuery;
	/** The one tool whose part of the chart the detail shows: the card of a tool opens it. */
	provider?: string;
}

const DAY_MS = 24 * 3_600_000;
const MOST_DAY_BARS = 31;
const utcDay = (ms: number) => new Date(ms).toISOString().slice(0, 10);

/** True where the query already holds the filters of the patch: the detail is narrowed to that mark. */
export function holds(query: WorkQuery, patch: WorkQuery): boolean {
	return filterText(narrow(query, patch)) === filterText(query);
}

/** The marks that the query is narrowed to, or all of them where it is narrowed to none. */
function narrowedTo<Mark>(
	marks: readonly Mark[],
	query: WorkQuery,
	patchOf: (mark: Mark) => WorkQuery,
) {
	const held = marks.filter(
		(mark) => filterText(patchOf(mark)) !== "" && holds(query, patchOf(mark)),
	);
	return held.length > 0 ? held : marks;
}

/** At most a month of days. A longer period counts in runs of seven days from its first day. */
function bucketsOf(
	days: readonly { start: number; count: number | null }[],
	bucket: TimeBucketSize,
	span: DateSpan | undefined,
): Pick<ChartSeries, "bucket" | "buckets"> {
	const step = bucket === "DAY" && days.length > MOST_DAY_BARS ? 7 : 1;
	const size = step === 7 ? "WEEK" : bucket;
	const buckets: ChartBucket[] = [];
	for (let index = 0; index < days.length; index += step) {
		const run = days.slice(index, index + step);
		const start = run[0]?.start ?? 0;
		const next = days[index + step]?.start ?? span?.to.getTime() ?? 0;
		buckets.push({
			start,
			count: run.some(({ count }) => count === null)
				? null
				: run.reduce((sum, { count }) => sum + (count ?? 0), 0),
			// `to` is the first day after the bar, as the link of a week of the calendar has it.
			patch: { from: utcDay(start), to: utcDay(Math.max(next, start + DAY_MS)) },
		});
	}
	return { bucket: size, buckets };
}

function seriesOf(
	overview: WorkOverviewData,
	query: WorkQuery,
	typeKey: (provider: string, kind: string) => string | undefined,
): ChartSeries[] {
	const all = (overview.measures ?? []).map((measure) => ({
		measure,
		type: typeKey(measure.provider, measure.kind),
	}));
	const shown = all.filter(
		({ type }) => query.type === undefined || (type !== undefined && query.type.includes(type)),
	);
	return shown.map(({ measure, type }) => ({
		key: measure.key,
		provider: measure.provider,
		kind: measure.kind,
		label: measure.label,
		total: measure.total,
		previous: measure.previous,
		...bucketsOf(measure.buckets, measure.bucket, overview.period.span),
		patch: type === undefined || shown.length === 1 ? undefined : { type: [type] },
	}));
}

function byPlace(overview: WorkOverviewData): ChartBreakdown | undefined {
	const rows = (overview.places ?? []).flatMap((table) =>
		table.rows.map((place) => ({
			key: place.key,
			reference: place.reference,
			weeks: place.weeks,
			patch: { place: [place.key] },
		})),
	);
	return rows.length > 0 ? { by: "place", rows } : undefined;
}

function byPerson(overview: WorkOverviewData): ChartBreakdown | undefined {
	const rows = (overview.newcomers?.rows ?? [])
		.map(({ person }) => ({
			key: person.login,
			person,
			patch: { person: [person.login] },
		}))
		.sort((a, b) => a.key.localeCompare(b.key));
	return rows.length > 0 ? { by: "person", rows } : undefined;
}

function chartOf(
	{ chart, query }: ChartDetailTarget,
	overview: WorkOverviewData,
	typeKey: (provider: string, kind: string) => string | undefined,
): Pick<ChartDetailData, "chart" | "breakdowns"> & { providers: readonly string[] } {
	switch (chart) {
		case "measures": {
			const series = seriesOf(overview, query, typeKey);
			return {
				chart: series.length > 0 ? { form: "bars", series } : undefined,
				providers: series.map(({ provider }) => provider),
			};
		}
		case "openRequests": {
			// A type is its key in the query. Its own query also names every status that is open.
			const types = narrowedTo(overview.openWork ?? [], query, (type) => ({
				type: filtersOf(type.query ?? "").type,
			})).map((type) => ({
				...type,
				lanes: narrowedTo(type.lanes, query, (lane) => filtersOf(lane.query)),
			}));
			return {
				chart: types.length > 0 ? { form: "lanes", types } : undefined,
				providers: types.map(({ provider }) => provider),
			};
		}
		case "flows": {
			const flows = overview.flows ?? [];
			return {
				chart: flows.length > 0 ? { form: "steps", flows } : undefined,
				providers: flows.map(({ provider }) => provider),
			};
		}
		case "years": {
			const years = narrowedTo(overview.years ?? [], query, ({ key }) => ({ type: [key] }));
			return {
				chart: years.length > 0 ? { form: "calendar", years } : undefined,
				providers: years.map(({ provider }) => provider),
			};
		}
		case "places": {
			const cut = byPlace(overview);
			return {
				breakdowns: cut && [cut],
				providers: (overview.places ?? []).map(({ provider }) => provider),
			};
		}
		case "newcomers": {
			const cut = byPerson(overview);
			return { breakdowns: cut && [cut], providers: [] };
		}
		case "reviewing": {
			const reviewing = overview.reviewing ?? [];
			return {
				chart: reviewing.length > 0 ? { form: "share", reviewing } : undefined,
				providers: reviewing.map(({ provider }) => provider),
			};
		}
		case "trends": {
			return { providers: [] };
		}
	}
}

/**
 * The detail of one chart of the overview, for the filters of its drawer. The host reads the
 * overview again for the period and the filters of the drawer, so the card and one mark of it
 * give the same body with other data. Without a chart and without a cut there is no detail.
 */
export function chartDetailOf(
	overview: WorkOverviewData,
	target: ChartDetailTarget,
	typeKey: (provider: string, kind: string) => string | undefined,
): ChartDetailData | undefined {
	const ofTool = <Row extends { provider: string }>(rows: readonly Row[] | undefined) =>
		rows?.filter((row) => target.provider === undefined || row.provider === target.provider);
	const { providers, chart, breakdowns } = chartOf(
		target,
		{
			...overview,
			measures: ofTool(overview.measures),
			openWork: ofTool(overview.openWork),
			flows: ofTool(overview.flows),
			places: ofTool(overview.places),
			reviewing: ofTool(overview.reviewing),
			years: ofTool(overview.years),
		},
		typeKey,
	);
	if (chart === undefined && breakdowns === undefined) {
		return undefined;
	}
	const sources = [...new Set(providers)].map((provider) => {
		const places = (overview.places ?? [])
			.filter((table) => table.provider === provider && table.total > 0)
			.map(({ total, noun }) => ({ count: total, noun }));
		return { provider, places: places.length > 0 ? places : undefined };
	});
	return {
		period: overview.period,
		chart,
		breakdowns,
		sources: sources.length > 0 ? sources : undefined,
	};
}
