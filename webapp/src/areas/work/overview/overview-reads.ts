import type { ActivityPeople, SourceActivitySummary } from "@/api/types.gen";

import type {
	OverviewCoverage,
	OverviewMeasure,
	OverviewNewcomer,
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
}

const DAY_MS = 24 * 3_600_000;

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
	const starts: number[] = [];
	for (
		let start = Date.UTC(
			summary.current.from.getUTCFullYear(),
			summary.current.from.getUTCMonth(),
			summary.current.from.getUTCDate(),
		);
		start < summary.current.to.getTime();
		start += DAY_MS
	) {
		starts.push(start);
	}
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
 * The overview that today's reads can fill: what needs the reader, how complete the history is,
 * new contributors, the counts per tool and the year of each tool. A block that no read gives is
 * left out, so the page shows nothing for it.
 */
export function overviewFromReads({
	period,
	people,
	summary,
	year,
	activityLabel,
}: OverviewReads): WorkOverviewData {
	const newcomers = people === undefined ? [] : newcomersOf(people);
	const measures = summary === undefined ? [] : measuresOf(summary, activityLabel);
	const years = year === undefined ? [] : yearsOf(year, activityLabel);
	const counted = summary?.current ?? people;
	return {
		period: {
			...period,
			span: counted === undefined ? undefined : { from: counted.from, to: counted.to },
		},
		coverage: people === undefined ? undefined : coverageOf(people),
		newcomers: newcomers.length > 0 ? { rows: newcomers } : undefined,
		measures: measures.length > 0 ? measures : undefined,
		years: years.length > 0 ? { tools: years } : undefined,
	};
}
