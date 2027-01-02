import { millisecondsInDay, millisecondsInWeek } from "date-fns/constants";

import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import type { OverviewYear } from "@/modules/context/queries/overview/work-overview";
import { yearsOf } from "@/modules/context/queries/overview/year-calendars";

const dayOf = (at: Date) => Math.floor(at.getTime() / millisecondsInDay) * millisecondsInDay;
const mondayOf = (at: Date) => dayOf(at) - ((at.getUTCDay() + 6) % 7) * millisecondsInDay;

/**
 * The calendar of one type for a story, from what happened to its pieces of work: the answer of
 * the count by type, with every piece of work once in each day and week, mapped as the page maps it.
 */
export function yearOfWork(
	type: Parameters<typeof yearsOf>[0][number],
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
	const countsFrom = (start: (at: Date) => number, step: number) => {
		const items = itemsBy(start);
		const first = start(from);
		const last = start(new Date(to.getTime() - 1));
		return Array.from(
			{ length: (last - first) / step + 1 },
			(_, index) => items.get(first + index * step)?.size ?? 0,
		);
	};
	return yearsOf([type], {
		from,
		to,
		groups: [
			{
				by: { type: type.key },
				count: new Set(inSpan.map(({ itemId }) => itemId)).size,
				weeks: countsFrom(mondayOf, millisecondsInWeek),
				days: countsFrom(dayOf, millisecondsInDay),
				latest: [],
				query: "",
			},
		],
	});
}
