import type { GetWorkCountsData, WorkCounts } from "@/api/types.gen";

import type { Noun, OverviewYear } from "./work-overview";

type Query = NonNullable<GetWorkCountsData["query"]>;

/** The days that the calendars cover, and whose work they count: the reader's own, or everybody's. */
export interface YearScope {
	days: { from: string; to: string };
	own: boolean;
}

/**
 * The weeks and the days of every type of these tools: one count by type. It names the tools and no
 * type, because a tool also names types that are no work of their own, such as a repository, and the
 * count refuses those.
 */
export function yearQuery(tools: readonly string[], { days, own }: YearScope) {
	return {
		of: "activity",
		person: own ? ["me"] : undefined,
		...days,
		tool: [...tools],
		by: ["type"],
	} satisfies Query;
}

interface YearType {
	key: string;
	label: string;
	provider: string;
	noun: Noun;
}

const DAY_MS = 24 * 3_600_000;

/**
 * The calendars of these types, in their own order. A type without a number is not known for this
 * reader, and a type with no work has nothing to draw: neither has a calendar, and neither has an
 * empty one. The days and the weeks are both the server's numbers of pieces of work: one that was
 * active on two days is in both days and once in their week, so the page never adds days up.
 */
export function yearsOf(
	types: readonly YearType[],
	{ groups, from, to }: Pick<WorkCounts, "groups" | "from" | "to">,
): OverviewYear[] {
	if (from === undefined || to === undefined) {
		return [];
	}
	return types.flatMap((type) => {
		const { count = 0, weeks, days } = groups.find(({ by }) => by.type === type.key) ?? {};
		return weeks === undefined || days === undefined || count === 0
			? []
			: [
					{
						key: type.key,
						title: type.label,
						provider: type.provider,
						noun: type.noun,
						span: { from, to },
						weeks,
						days: days.flatMap((held, index) =>
							held === 0 ? [] : [{ day: new Date(from.getTime() + index * DAY_MS), count: held }],
						),
					},
				];
	});
}
