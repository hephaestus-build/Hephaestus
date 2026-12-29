import type {
	MentoringActivity,
	PeriodUsage,
	ReasonCount,
	ReviewBucket,
	ReviewOverview,
	ReviewTiming,
} from "@/api/types.gen";
import {
	scopeSearch,
	type OutcomeScope,
} from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import type { ReviewRange } from "@/areas/reviews/admin/practice-reviews/review-range";
import type { LaneSelection } from "@/components/patterns/metrics/DayLanes";
import { utcBucketLabel, utcBucketWindow } from "@/components/patterns/metrics/time-buckets";
import { toUtcDayParam, utcDayWindow } from "@/lib/date-range-search";
import { formatUtcDayRange, formatUtcShortDay, formatUtcShortMonth } from "@/lib/dates";
import type { LoadState, PanelState } from "@/lib/panel-state";

/** The reads of one period. Mentoring and usage can be missing while the reviews are there. */
export interface OverviewPeriod {
	overview: ReviewOverview;
	activity?: MentoringActivity;
	usage?: PeriodUsage;
	timing?: ReviewTiming;
	delivered?: ReasonCount[];
	withheld?: ReasonCount[];
}

/** One period with everything that belongs to it, so that a figure never stands under another range. */
export interface PeriodView {
	period: OverviewPeriod;
	previous?: OverviewPeriod;
	/** The range of these figures. The chosen one can still be loading. */
	range: ReviewRange;
	scope: OutcomeScope;
	/** Whether the chosen range is still loading. */
	updating?: boolean;
	/** The state of the reads that can be missing from the period. Absent when both are there. */
	mentoring?: LoadState;
	usage?: LoadState;
	details?: Record<string, LoadState>;
}

export type PeriodState = PanelState<PeriodView>;

export const runDays = ({ activity }: OverviewPeriod) => activity?.days ?? [];

export const modelCalls = ({ usage }: OverviewPeriod) => usage?.models ?? [];

/** The parts of the Activity page that a card opens, as the address names them. */
export type ActivityPart = "results" | "reviews" | "mentoring" | "resources";

export type StageKey = "reviews" | "results" | "feedback";

const shortDay = new Intl.DateTimeFormat("en-GB", {
	weekday: "short",
	day: "numeric",
	month: "short",
	timeZone: "UTC",
});

/** "Thu 10 Dec" for a day; the first and last day for a week, and the month for a month. */
export function intervalLabels({ buckets, bucket, from, to }: ReviewOverview) {
	return buckets.map(({ start }) =>
		bucket === "DAY"
			? shortDay.format(start).replace(",", "")
			: utcBucketLabel(start, bucket, { from, to }).replace(" (UTC)", ""),
	);
}

/** Weekly marks for days, so the same weekday stands under each, and up to six for longer steps. */
export function axisTicks({ buckets, bucket }: ReviewOverview) {
	const last = buckets.length - 1;
	const step = bucket === "DAY" && last > 7 ? 7 * Math.ceil(last / 42) : Math.ceil(last / 6) || 1;
	return buckets.flatMap(({ start }, index) => {
		if ((last - index) % step !== 0) {
			return [];
		}
		if (index === last) {
			return [{ index, label: bucket === "DAY" ? "Today so far" : "Until today" }];
		}
		return [
			{ index, label: bucket === "MONTH" ? formatUtcShortMonth(start) : formatUtcShortDay(start) },
		];
	});
}

/** The instants of the selected intervals, or of the whole period. */
export function selectedSpan(overview: ReviewOverview, selection?: LaneSelection) {
	const first = overview.buckets[selection?.from ?? 0];
	const last = overview.buckets[selection?.to ?? overview.buckets.length - 1];
	if (!first || !last) {
		return { from: overview.from, to: overview.to };
	}
	return {
		from: utcBucketWindow(first.start, overview.bucket, overview).from,
		to: utcBucketWindow(last.start, overview.bucket, overview).to,
	};
}

/** The intervals that hold the UTC days that an address names. */
export function selectionOfDays(
	overview: ReviewOverview,
	days: { from?: string; to?: string },
): LaneSelection | undefined {
	const { from, to } = utcDayWindow({ from: days.from, to: days.to ?? days.from });
	if (!from || !to) {
		return undefined;
	}
	const held = overview.buckets.flatMap(({ start }, index) => {
		const interval = utcBucketWindow(start, overview.bucket, overview);
		return interval.from < to && interval.to > from ? [index] : [];
	});
	const [first] = held;
	const last = held.at(-1);
	return first === undefined || last === undefined ? undefined : { from: first, to: last };
}

/** The first and last UTC day of the selected intervals, as an address names them. */
export function daysOfSelection(overview: ReviewOverview, selection?: LaneSelection) {
	if (!selection) {
		return { from: undefined, to: undefined };
	}
	const { from, to } = selectedSpan(overview, selection);
	return { from: toUtcDayParam(from), to: toUtcDayParam(new Date(to.getTime() - 1)) };
}

export function selectionLabel(overview: ReviewOverview, selection: LaneSelection) {
	const { from, to } = selectedSpan(overview, selection);
	return selection.from === selection.to
		? (intervalLabels(overview)[selection.from] ?? "")
		: formatUtcDayRange(from, new Date(to.getTime() - 1));
}

/** The lists filter on whole days, so a count and its list cover the same days. */
export function selectedSearch(
	overview: ReviewOverview,
	scope: OutcomeScope,
	selection?: LaneSelection,
) {
	if (!selection) {
		return scopeSearch(scope);
	}
	return {
		...scopeSearch(scope),
		...daysOfSelection(overview, selection),
		utcDates: true as const,
	};
}

export function selectedBuckets(overview: ReviewOverview, selection?: LaneSelection) {
	return selection ? overview.buckets.slice(selection.from, selection.to + 1) : overview.buckets;
}

/** `null` as soon as the server withholds one part, because a smaller total would be wrong. */
export function stageTotal(buckets: readonly ReviewBucket[], stage: StageKey) {
	let total = 0;
	for (const bucket of buckets) {
		const count = bucket[stage];
		if (count === null) {
			return null;
		}
		total += count;
	}
	return total;
}

/** A period with so few reviews that naming them says more than counting them. */
export function hasFewReviews({ buckets }: ReviewOverview) {
	const total = stageTotal(buckets, "reviews");
	return total !== null && total > 0 && total <= 5;
}

export function stageCounts(
	buckets: readonly ReviewBucket[],
	stage: StageKey | "workKinds",
): Record<string, number> {
	const counts: Record<string, number> = {};
	for (const bucket of buckets) {
		for (const [key, count] of Object.entries(bucket.breakdown?.[stage] ?? {})) {
			counts[key] = (counts[key] ?? 0) + count;
		}
	}
	return counts;
}

export function within<T extends { day: Date }>(
	rows: readonly T[],
	span: { from: Date; to: Date },
) {
	return rows.filter(({ day }) => day >= span.from && day < span.to);
}

interface EarlierCounts {
	label: string;
	counts: (number | null)[];
}

const FOUR_WEEKS_MS = 28 * 86_400_000;

/** One count of a period at one position of its axis. `null` when the server withholds it. */
export type ReadAt = (period: OverviewPeriod, index: number) => number | null;

export const reviewsAt: ReadAt = ({ overview }, index) => overview.buckets[index]?.reviews ?? null;

/**
 * What each interval is measured against. A month of days starts on another weekday than the month
 * before, so each day looks back exactly four weeks: a Monday then never stands against a Sunday.
 */
export function earlierCounts(
	current: OverviewPeriod,
	previous: OverviewPeriod | undefined,
	read: ReadAt,
): EarlierCounts | undefined {
	const now = current.overview;
	const before = previous?.overview;
	if (
		!previous ||
		!before ||
		before.bucket !== now.bucket ||
		before.buckets.length !== now.buckets.length ||
		before.to.getTime() !== now.from.getTime()
	) {
		return undefined;
	}
	if (now.bucket !== "DAY" || now.buckets.length < 28) {
		return {
			label: "Previous period",
			counts: before.buckets.map((_, index) => read(previous, index)),
		};
	}
	const byDay = new Map(
		[previous, current].flatMap((period) =>
			period.overview.buckets.map(
				({ start }, index) => [start.getTime(), read(period, index)] as const,
			),
		),
	);
	return {
		label: "Same weekday, 4 weeks earlier",
		counts: now.buckets.map(({ start }) => byDay.get(start.getTime() - FOUR_WEEKS_MS) ?? null),
	};
}
