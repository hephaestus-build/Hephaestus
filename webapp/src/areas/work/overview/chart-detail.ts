import { ACTIVITY_RANGE_DEFS } from "@/areas/work/activity/activity-range";
import { CHART_PRESETS } from "@/areas/work/chart-level";
import { filtersOf, filterText, narrow, type WorkQuery } from "@/areas/work/work-address";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";

import type { TimeBucketSize } from "@/api/types.gen";
import type { OverviewBlock } from "./overview-order";
import type {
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

/** Everything that the detail of one chart shows. A part without data is left out. */
export interface ChartDetailData {
	period: WorkOverviewData["period"];
	chart?: ChartDetailChart;
	/** The tools that the numbers come from. */
	sources?: readonly ChartSource[];
}

/** One tool that the numbers of a chart come from. */
export interface ChartSource {
	provider: string;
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

function chartOf(
	{ chart, query }: ChartDetailTarget,
	overview: WorkOverviewData,
	typeKey: (provider: string, kind: string) => string | undefined,
): Pick<ChartDetailData, "chart"> & { providers: readonly string[] } {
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
 * give the same body with other data. Without a chart there is no detail.
 */
export function chartDetailOf(
	overview: WorkOverviewData,
	target: ChartDetailTarget,
	typeKey: (provider: string, kind: string) => string | undefined,
): ChartDetailData | undefined {
	const ofTool = <Row extends { provider: string }>(rows: readonly Row[] | undefined) =>
		rows?.filter((row) => target.provider === undefined || row.provider === target.provider);
	const { providers, chart } = chartOf(
		target,
		{
			...overview,
			measures: ofTool(overview.measures),
			openWork: ofTool(overview.openWork),
			flows: ofTool(overview.flows),
			reviewing: ofTool(overview.reviewing),
			years: ofTool(overview.years),
		},
		typeKey,
	);
	if (chart === undefined) {
		return undefined;
	}
	const sources = [...new Set(providers)].map((provider) => ({ provider }));

	return {
		period: overview.period,
		chart,
		sources: sources.length > 0 ? sources : undefined,
	};
}
