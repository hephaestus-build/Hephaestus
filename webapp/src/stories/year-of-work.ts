import { millisecondsInDay, millisecondsInWeek } from "date-fns/constants";

import type { OverviewYear } from "@/areas/work/overview/work-overview";
import { yearOf, yearTypesOf } from "@/areas/work/overview/year-calendars";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";

const dayOf = (at: Date) => Math.floor(at.getTime() / millisecondsInDay) * millisecondsInDay;
const mondayOf = (at: Date) => dayOf(at) - ((at.getUTCDay() + 6) % 7) * millisecondsInDay;

/**
 * The calendar of one type for a story, from what happened to its pieces of work: the answers of
 * the counts by week and by day, each with every piece of work once, mapped as the page maps them.
 */
export function yearOfWork(
	type: Parameters<typeof yearOf>[0]["type"],
	{ from, to }: DateSpan,
	events: readonly { itemId: string; at: Date }[],
): OverviewYear[] {
	const inSpan = events.filter(({ at }) => at >= from && at < to);
	const itemsBy = (start: (at: Date) => number) => {
		const items = new Map<number, Set<string>>();
		for (const { itemId, at } of inSpan) {
			items.set(start(at), (items.get(start(at)) ?? new Set()).add(itemId));
		}
		return items;
	};
	const byWeek = itemsBy(mondayOf);
	const first = mondayOf(from);
	const last = mondayOf(new Date(to.getTime() - 1));
	const weeks = Array.from(
		{ length: (last - first) / millisecondsInWeek + 1 },
		(_, index) => byWeek.get(first + index * millisecondsInWeek)?.size ?? 0,
	);
	const count = new Set(inSpan.map(({ itemId }) => itemId)).size;
	const group = { latest: [], query: "" };
	const days = [...itemsBy(dayOf)].map(([day, items]) => ({
		...group,
		by: { day: new Date(day).toISOString().slice(0, 10) },
		count: items.size,
	}));
	return yearTypesOf([type], {
		groups: [{ ...group, by: { type: type.key }, count, weeks }],
	}).flatMap((active) => yearOf(active, { from, to, groups: days }) ?? []);
}
