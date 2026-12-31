import { addDays, addHours, differenceInCalendarDays } from "date-fns";

import type { GetOwnActivityBySourceData } from "@/api/types.gen";
import type { FilterOption } from "@/components/patterns/results/FilterToggle";
import {
	dayAfterInstant,
	dayStartInstant,
	fromDayParam,
	toDayParam,
	toUtcDayParam,
} from "@/lib/date-range-search";
import { formatDayRange } from "@/lib/dates";
import { capitalise } from "@/lib/text";

import { ACTIVITY_RANGE_DEFS, ACTIVITY_RANGES, type ActivityRange } from "./activity-range";

/** The ranges one press picks: the rolling windows that end now. */
export const ACTIVITY_PRESETS = ACTIVITY_RANGES;

export type ActivityPreset = ActivityRange;

export const DEFAULT_ACTIVITY_PRESET = "90d" satisfies ActivityPreset;

/**
 * The first day a custom period may start on: no provider history is older, and a day centuries
 * back would only draw tens of thousands of empty weeks.
 */
export const EARLIEST_CUSTOM_DAY = new Date(2000, 0, 1);

/** The reads of work count at most this many days. */
export const LONGEST_PERIOD_DAYS = 400;

/** How many days a custom period has, both ends included. */
export function daysOf({ from, to }: { from: Date; to: Date }) {
	return differenceInCalendarDays(to, from) + 1;
}

/** What activity counts: a preset, or the days from one to another, both included, in local time. */
export type ActivityPeriod =
	| { kind: "preset"; preset: ActivityPreset }
	| { kind: "custom"; from: Date; to: Date };

export const ACTIVITY_PRESET_OPTIONS: readonly FilterOption<ActivityPreset>[] =
	ACTIVITY_PRESETS.map((value) => ({
		value,
		label: ACTIVITY_RANGE_DEFS[value].label,
		shortLabel: ACTIVITY_RANGE_DEFS[value].shortLabel,
	}));

/** The URL's period: its days when both are valid, in order and not too many, else its preset. */
export function periodFromSearch(search: {
	range: ActivityPreset;
	from?: string;
	to?: string;
}): ActivityPeriod {
	const from = fromDayParam(search.from);
	const to = fromDayParam(search.to);
	if (
		from !== undefined &&
		to !== undefined &&
		from <= to &&
		daysOf({ from, to }) <= LONGEST_PERIOD_DAYS
	) {
		return { kind: "custom", from, to };
	}
	return { kind: "preset", preset: search.range };
}

/** The search params that write a period; a custom period leaves the preset at its default. */
export function periodSearch(period: ActivityPeriod): {
	range: ActivityPreset | undefined;
	from: string | undefined;
	to: string | undefined;
} {
	return period.kind === "preset"
		? { range: period.preset, from: undefined, to: undefined }
		: { range: undefined, from: toDayParam(period.from), to: toDayParam(period.to) };
}

type PeriodQuery = Pick<NonNullable<GetOwnActivityBySourceData["query"]>, "range" | "from" | "to">;

/**
 * The period as the server reads it. A preset is the server's, so it ends whenever the server reads
 * it and the query key stays the same while the clock moves.
 */
export function periodQuery(period: ActivityPeriod): PeriodQuery {
	return period.kind === "preset"
		? { range: period.preset }
		: { range: "custom", from: dayStartInstant(period.from), to: dayAfterInstant(period.to) };
}

const DAY_HOURS = 24;

/**
 * The period as the reads of work take it: its first UTC day, and the UTC day after its last. A
 * preset ends with today.
 */
export function periodUtcDays(period: ActivityPeriod, today: Date): { from: string; to: string } {
	if (period.kind === "custom") {
		return { from: toDayParam(period.from), to: toDayParam(addDays(period.to, 1)) };
	}
	// By the hour, because a local day of 23 hours would move the UTC day.
	const { days } = ACTIVITY_RANGE_DEFS[period.preset];
	return {
		from: toUtcDayParam(addHours(today, (1 - days) * DAY_HOURS)),
		to: toUtcDayParam(addHours(today, DAY_HOURS)),
	};
}

/** "Last 90 days", "1–31 March 2026". */
export function periodLabel(period: ActivityPeriod): string {
	return period.kind === "preset"
		? ACTIVITY_RANGE_DEFS[period.preset].label
		: formatDayRange(period.from, period.to);
}

/** The period of the same length just before a period, by its name after "than": "the previous 30 days". */
function previousPeriodName(period: ActivityPeriod): string {
	return period.kind === "preset"
		? ACTIVITY_RANGE_DEFS[period.preset].previous
		: daysBefore(daysOf(period));
}

/** The same period as the label of a figure: "Previous 30 days". */
export function previousPeriodLabel(period: ActivityPeriod): string {
	return capitalise(previousPeriodName(period).replace(/^the /u, ""));
}

function daysBefore(days: number): string {
	return days === 1 ? "the day before" : `the previous ${days} days`;
}
