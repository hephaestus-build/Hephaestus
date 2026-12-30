import type { ActivityPeople, OpenWork, SourceActivitySummary, WorkItem } from "@/api/types.gen";
import { groupOpenWork } from "@/areas/work/activity/open-work-groups";
import { isVisibleReference } from "@/lib/item-reference";

import type {
	OverviewAttention,
	OverviewCoverage,
	OverviewMeasure,
	OverviewNewcomer,
	OverviewYear,
	ReviewSectionTitles,
	WorkOverviewData,
} from "./work-overview";

export interface OverviewReads {
	/** The period as the page says it: "Last 30 days" and "Previous 30 days". */
	period: { label: string; previous: string };
	/**
	 * The reader's own open work: `getOpenWorkOptions`. With it the overview has "Needs your
	 * attention", so pass it only where a connected tool declares review sections.
	 */
	openWork?: OpenWork;
	/** The people read of the same period: `getActivityPeopleOptions`. */
	people?: ActivityPeople;
	/** The counts per tool and day of the same period: `getSourceActivitySummaryOptions`. */
	summary: SourceActivitySummary;
	/** The same read for the last year, `range=1y`: the calendar of each tool. */
	year?: SourceActivitySummary;
	/** A count's name in its tool's words, "Issues closed". A kind that its tool does not name has no row. */
	activityLabel: (provider: string, kind: string) => string | undefined;
	/** The titles of a tool's review sections, from its declaration. A tool without them has no entry in what waits for the reader. */
	reviewSections: (provider: string) => ReviewSectionTitles | undefined;
}

const DAY_MS = 24 * 3_600_000;

const providerOf = (item: WorkItem) =>
	isVisibleReference(item.reference) ? item.reference.origin.provider : undefined;

function oldestOf(items: readonly WorkItem[]): Date | undefined {
	let oldest: Date | undefined;
	for (const { createdAt } of items) {
		if (createdAt !== undefined && (oldest === undefined || createdAt < oldest)) {
			oldest = createdAt;
		}
	}
	return oldest;
}

/**
 * What waits for the reader, from their own open work, by the page's own grouping: a review that
 * is requested from them and that nobody covered, and their own pull requests that came back. A
 * request to one of their teams comes last, marked as the team's. Each tool has its own entries
 * under its own titles, because two tools never add up. A section with nothing has no entry.
 */
export function attentionOf(
	open: OpenWork,
	reviewSections: OverviewReads["reviewSections"],
): OverviewAttention[] {
	const groups = groupOpenWork(open);
	const mine = "person=me&role=author&state=open";
	const sections = [
		{
			key: "requests",
			title: "requests",
			query: "waits=review&waitsFor=me",
			items: groups["review-requested"],
			more: open.reviewRequests.hasMore,
		},
		{
			key: "changes",
			title: "changes",
			query: `${mine}&waits=author`,
			items: groups.returned.filter(
				(item) => item.checks !== "FAILURE" || item.reviewDecision === "CHANGES_REQUESTED",
			),
			more: open.pullRequests.hasMore,
		},
		{
			key: "failed",
			title: "failed",
			query: `${mine}&waits=checks`,
			items: groups.returned.filter((item) => item.checks === "FAILURE"),
			more: open.pullRequests.hasMore,
		},
		// Asked of a team of the reader: after everything that is asked of the reader.
		{
			key: "team-requests",
			title: "requests",
			query: "waits=review&waitsFor=my-teams",
			items: groups["team-requested"],
			more: open.teamReviewRequests.hasMore,
			team: true,
		},
	] as const;
	const entries: OverviewAttention[] = [];
	for (const section of sections) {
		const byTool = new Map<string, WorkItem[]>();
		for (const item of section.items) {
			const provider = providerOf(item);
			if (provider !== undefined) {
				byTool.set(provider, [...(byTool.get(provider) ?? []), item]);
			}
		}
		for (const [provider, items] of byTool) {
			const titles = reviewSections(provider);
			if (titles !== undefined) {
				entries.push({
					key: `${section.key}-${provider}`,
					label: titles[section.title],
					...("team" in section && { team: true }),
					count: items.length,
					more: section.more,
					oldest: oldestOf(items),
					provider,
					kind: "scm.pull_request",
					query: `tool=${provider.toLowerCase()}&${section.query}`,
				});
			}
		}
	}
	return entries;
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
	openWork,
	people,
	summary,
	year,
	activityLabel,
	reviewSections,
}: OverviewReads): WorkOverviewData {
	const attention = openWork === undefined ? [] : attentionOf(openWork, reviewSections);
	const newcomers = people === undefined ? [] : newcomersOf(people);
	const measures = measuresOf(summary, activityLabel);
	const years = year === undefined ? [] : yearsOf(year, activityLabel);
	return {
		period: { ...period, span: { from: summary.current.from, to: summary.current.to } },
		coverage: people === undefined ? undefined : coverageOf(people),
		attention: openWork === undefined ? undefined : attention,
		newcomers: newcomers.length > 0 ? { rows: newcomers } : undefined,
		measures: measures.length > 0 ? measures : undefined,
		years: years.length > 0 ? { tools: years } : undefined,
	};
}
