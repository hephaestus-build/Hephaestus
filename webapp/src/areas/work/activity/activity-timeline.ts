import {
	addDays,
	differenceInCalendarDays,
	differenceInCalendarMonths,
	differenceInCalendarYears,
	eachDayOfInterval,
	eachMonthOfInterval,
	eachWeekOfInterval,
	eachYearOfInterval,
	format,
	startOfDay,
	subDays,
} from "date-fns";
import type { ProviderOrigin } from "@/api/types.gen";
import { refKey } from "@/integrations/items/ladder";
import { itemLevel } from "@/integrations/levels/level-kinds";
import { typeOfReference } from "@/integrations/registry";
import { formatDayRange } from "@/lib/dates";
import { isVisibleReference, type Visible } from "@/lib/item-reference";
import type { ActivityPeriod } from "./activity-period";
import { ACTIVITY_RANGE_DEFS } from "./activity-range";
import type { SourceActivity } from "./SourceActivityRow";
import type { TimelineRow } from "./timeline-events";

type TimelineItem = TimelineRow["item"] | SourceActivity;

export interface PlaceActivity {
	key: string;
	place?: Visible;
	origin?: ProviderOrigin;
	items: TimelineItem[];
}

/** An explicit unavailable place rules out a fallback to the repository. */
function placeOf(item: TimelineItem) {
	const ref = "reference" in item ? item.reference : item.work?.reference;
	if (!isVisibleReference(ref)) {
		return;
	}
	const place = ref.place ?? ("reference" in item ? undefined : item.work?.repository?.reference);
	return isVisibleReference(place) && place.origin.sourceKey === ref.origin.sourceKey
		? place
		: undefined;
}

function latest(item: TimelineItem) {
	return Math.max(item.lastOccurredAt.getTime(), item.outcome?.recordedAt.getTime() ?? -Infinity);
}

export function byLatestPlace(items: readonly TimelineItem[]) {
	const places = new Map<string, PlaceActivity>();
	for (const item of [...items].sort((a, b) => latest(b) - latest(a))) {
		const place = placeOf(item);
		const origin = !place && "reference" in item ? item.reference.origin : undefined;
		const unplaced = origin
			? JSON.stringify(["source", origin.provider, origin.sourceKey])
			: "unplaced";
		const key = place ? refKey(place) : unplaced;
		const group = places.get(key) ?? { key, place, origin, items: [] };
		group.items.push(item);
		places.set(key, group);
	}
	return [...places.values()];
}

/** The latest review can fall outside the selected history. Discard it before sorting or drawing the axis. */
export function memberActivity(
	source: readonly TimelineRow["item"][],
	period: ActivityPeriod,
	today: Date,
	sourceItems: readonly SourceActivity[] = [],
) {
	const dates: Date[] = [];
	const items = [...source, ...sourceItems].map((item) => {
		dates.push(item.lastOccurredAt);
		if (isVisibleReference("reference" in item ? item.reference : item.work?.reference)) {
			for (const event of item.occurrences) {
				dates.push(event.occurredAt);
			}
			const at = item.outcome?.recordedAt;
			if (at && includesDate(period, today, at)) {
				dates.push(at);
				return item;
			}
		}
		return item.outcome ? { ...item, outcome: undefined } : item;
	});
	return {
		places: byLatestPlace(items),
		columns: timelineAxis(period, today, dates),
	};
}

/**
 * The work that the rows of a member's timeline open, in the order of the rows. Previous and Next
 * of an open row follow it.
 */
export function timelineItems(...activity: Parameters<typeof memberActivity>) {
	return memberActivity(...activity).places.flatMap((place) =>
		place.items.flatMap((item) => {
			if (item.hasLinkedWork || item.itemId === undefined) {
				return [];
			}
			const reference = "reference" in item ? item.reference : item.work?.reference;
			return [
				itemLevel(
					item.itemId,
					isVisibleReference(reference) ? typeOfReference(reference) : undefined,
				),
			];
		}),
	);
}

function includesDate(period: ActivityPeriod, today: Date, date: Date) {
	if (period.kind === "custom") {
		return date >= startOfDay(period.from) && date < addDays(startOfDay(period.to), 1);
	}
	return (
		date <= today &&
		(period.preset === "all" || date >= subDays(today, ACTIVITY_RANGE_DEFS[period.preset].days))
	);
}

const MAX_COLUMNS = 14;

function starts(start: Date, end: Date) {
	const interval = { start, end };
	if (differenceInCalendarDays(end, start) < MAX_COLUMNS) {
		return { ticks: eachDayOfInterval(interval), unit: "day" };
	}
	if (differenceInCalendarDays(end, start) < 7 * (MAX_COLUMNS - 1)) {
		return { ticks: eachWeekOfInterval(interval, { weekStartsOn: 1 }), unit: "week" };
	}
	if (differenceInCalendarMonths(end, start) < MAX_COLUMNS) {
		return { ticks: eachMonthOfInterval(interval), unit: "month" };
	}
	const step = Math.ceil((differenceInCalendarYears(end, start) + 1) / MAX_COLUMNS);
	return { ticks: eachYearOfInterval(interval, { step }), unit: "year" };
}

/** Use the same local dates as the work log. A rolling preset can cross midnight after the read. */
export function timelineAxis(period: ActivityPeriod, today: Date, dates: readonly Date[]) {
	let from = period.kind === "custom" ? period.from : today;
	let to = period.kind === "custom" ? period.to : today;
	if (period.kind === "preset") {
		if (period.preset !== "all") {
			from = subDays(today, ACTIVITY_RANGE_DEFS[period.preset].days);
		}
		for (const date of dates) {
			if (date < from) {
				from = date;
			}
			if (date > to) {
				to = date;
			}
		}
	}
	const start = startOfDay(from);
	const end = startOfDay(to);
	const { ticks, unit } = starts(start, end);
	return ticks.map((tick, index) => {
		const first = index === 0 ? start : tick;
		const after = ticks[index + 1] ?? addDays(end, 1);
		const last = subDays(after, 1);
		const year = String(first.getFullYear());
		const top = unit === "year" ? year : format(first, unit === "day" ? "EEE" : "MMM");
		let bottom = unit === "month" ? year : String(first.getDate());
		if (unit === "year") {
			bottom = last.getFullYear() === first.getFullYear() ? "" : String(last.getFullYear());
		}
		return { first, after, unit, top, bottom, label: formatDayRange(first, last) };
	});
}

export type TimelineColumn = ReturnType<typeof timelineAxis>[number];

/** Events arrive newest first. A later decision supersedes an earlier one, even after more comments. */
export function cellEvents<T extends { at: Date; decisive: boolean }>(
	events: readonly T[],
	column: TimelineColumn,
) {
	const inside = events.filter(({ at }) => at >= column.first && at < column.after);
	return { inside, primary: inside.find((event) => event.decisive) ?? inside[0] };
}
