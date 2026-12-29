import { millisecondsInDay } from "date-fns/constants";
import type { ReviewOverview, MentoringActivity, PeriodUsage, ReviewBucket } from "@/api/types.gen";
import { utcBucketWindow } from "@/components/patterns/metrics/time-buckets";

type Timeline = Pick<ReviewOverview, "bucket" | "from" | "to"> & {
	buckets: { start: Date }[];
};

/** The all-time review query starts at the first review. Calls and turns can predate it. */
export function runTimeline(
	overview: ReviewOverview | undefined,
	activity: MentoringActivity | undefined,
	usage: PeriodUsage | undefined,
	scope: { from?: Date; to?: Date },
): Timeline | undefined {
	const to = overview?.to ?? scope.to ?? activity?.asOf ?? usage?.to;
	if (!to) {
		return undefined;
	}
	let from = scope.from ?? to;
	if (!scope.from) {
		for (const rows of [activity?.days ?? [], activity?.testDays ?? [], usage?.models ?? []]) {
			for (const row of rows) {
				if (row.day < from) {
					from = row.day;
				}
			}
		}
	}
	if (overview && from >= overview.from) {
		return overview;
	}
	if (from >= to) {
		return undefined;
	}
	const days = (to.getTime() - from.getTime()) / millisecondsInDay;
	const timeline: Timeline = { from, to, bucket: "DAY", buckets: [] };
	const start = new Date(from);
	// Do not split a weekly review count between calendar months.
	if (days > 184 && overview?.bucket !== "WEEK") {
		timeline.bucket = "MONTH";
		start.setUTCDate(1);
	} else if (days > 31) {
		timeline.bucket = "WEEK";
		start.setUTCDate(start.getUTCDate() - ((start.getUTCDay() + 6) % 7));
	}
	for (let date = start; date < to; date = utcBucketWindow(date, timeline.bucket).to) {
		timeline.buckets.push({ start: date });
	}
	return timeline;
}

export function byDate<T extends { day: Date }>(
	timeline: Timeline,
	rows: T[],
	measure: (rows: T[]) => { count: number | null; summary?: string; detail?: string },
) {
	return timeline.buckets.map(({ start }) => {
		const { from, to } = utcBucketWindow(start, timeline.bucket, timeline);
		return {
			start: start.getTime(),
			...measure(rows.filter(({ day }) => day >= from && day < to)),
		};
	});
}

export function mergeBreakdowns(rows: ReviewOverview["buckets"]) {
	const combined: NonNullable<ReviewOverview["buckets"][number]["breakdown"]> = {};
	for (const key of ["reviews", "results", "feedback", "workKinds"] as const) {
		const sums: Record<string, number> = {};
		for (const row of rows) {
			for (const [name, count] of Object.entries(row.breakdown?.[key] ?? {})) {
				sums[name] = (sums[name] ?? 0) + count;
			}
		}
		combined[key] = sums;
	}
	return combined;
}

/** A conversation can precede the first review. Keep those dates at the same position in every chart. */
export function alignReviewDates(overview: ReviewOverview, timeline?: Timeline): ReviewOverview {
	if (!timeline || timeline.from >= overview.from) {
		return overview;
	}
	if (timeline.bucket === "DAY" && overview.bucket === "DAY") {
		const rows = new Map(overview.buckets.map((row) => [row.start.getTime(), row]));
		return {
			...overview,
			...timeline,
			buckets: timeline.buckets.map(
				({ start }) =>
					rows.get(start.getTime()) ?? {
						start,
						reviews: 0,
						results: 0,
						feedback: 0,
						breakdown: {},
					},
			),
		};
	}
	const buckets = timeline.buckets.map(({ start }) => {
		const { to } = utcBucketWindow(start, timeline.bucket, timeline);
		const rows = overview.buckets.filter((row) => row.start >= start && row.start < to);
		const total = (key: "reviews" | "results" | "feedback") =>
			rows.some((row) => row[key] === null)
				? null
				: rows.reduce((n, row) => n + (row[key] ?? 0), 0);
		return {
			start,
			reviews: total("reviews"),
			results: total("results"),
			feedback: total("feedback"),
			breakdown: mergeBreakdowns(rows),
		} satisfies ReviewBucket;
	});
	return { ...overview, ...timeline, buckets };
}
