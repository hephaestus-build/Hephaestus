import type { GetWorkCountsData, WorkCounts } from "@/api/types.gen";

import type { Noun, OverviewYear } from "./work-overview";

type Query = NonNullable<GetWorkCountsData["query"]>;

/** The days that the calendars cover, and whose work they count: the reader's own, or everybody's. */
export interface YearScope {
	days: { from: string; to: string };
	own: boolean;
}

const ofScope = ({ days, own }: YearScope) =>
	({ of: "activity", person: own ? ["me"] : undefined, ...days }) satisfies Query;

/**
 * Which types of these tools had activity, and in which weeks: one count by type. It names the tools
 * and no type, because a tool also names types that are no work of their own, such as a repository,
 * and the count refuses those.
 */
export function yearWeeksQuery(tools: readonly string[], scope: YearScope) {
	return { ...ofScope(scope), tool: [...tools], by: ["type"] } satisfies Query;
}

/** The days of one type. The count takes one type at a time, as no number adds two types. */
export function yearDaysQuery(type: string, scope: YearScope) {
	return { ...ofScope(scope), type: [type], by: ["day"] } satisfies Query;
}

interface YearType {
	key: string;
	label: string;
	provider: string;
	noun: Noun;
}

/**
 * The types that have a calendar, in their own order, each with its weeks. A type without a
 * number is not known for this reader, and a type with no work has nothing to draw: neither has
 * a calendar, and neither has an empty one.
 */
export function yearTypesOf<Type extends YearType>(
	types: readonly Type[],
	{ groups }: Pick<WorkCounts, "groups">,
): { type: Type; weeks: readonly number[] }[] {
	return types.flatMap((type) => {
		const group = groups.find(({ by }) => by.type === type.key);
		return group?.weeks === undefined || (group.count ?? 0) === 0
			? []
			: [{ type, weeks: group.weeks }];
	});
}

/**
 * The calendar of one type. The days and the weeks are both the server's numbers of pieces of
 * work: one that was active on two days is in both days and once in their week, so the page never
 * adds days up.
 */
export function yearOf(
	{ type, weeks }: { type: YearType; weeks: readonly number[] },
	{ groups, from, to }: Pick<WorkCounts, "groups" | "from" | "to">,
): OverviewYear | undefined {
	if (from === undefined || to === undefined) {
		return undefined;
	}
	return {
		key: type.key,
		title: type.label,
		provider: type.provider,
		noun: type.noun,
		span: { from, to },
		weeks,
		days: groups.flatMap(({ by, count }) =>
			by.day === undefined || count === undefined
				? []
				: [{ day: new Date(`${by.day}T00:00:00Z`), count }],
		),
	};
}
