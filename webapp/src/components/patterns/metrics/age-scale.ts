const MINUTE_MS = 60_000;
const HOUR_MS = 60 * MINUTE_MS;
const DAY_MS = 24 * HOUR_MS;

/** The marks of an age axis, each a length a reader says without a calculator. */
export const AGE_TICKS = [
	{ ms: HOUR_MS, label: "1\u00A0h" },
	{ ms: DAY_MS, label: "1\u00A0d" },
	{ ms: 3 * DAY_MS, label: "3\u00A0d" },
	{ ms: 7 * DAY_MS, label: "1\u00A0wk" },
	{ ms: 30 * DAY_MS, label: "1\u00A0mo" },
	{ ms: 90 * DAY_MS, label: "3\u00A0mo" },
	{ ms: 365 * DAY_MS, label: "1\u00A0yr" },
] as const;

const YEARS = { ms: 365 * DAY_MS, short: "yr", one: "year", many: "years" } as const;
/** Each unit with the age under which it is the one to write. Anything older is written in years. */
const UNITS = [
	{ under: HOUR_MS, ms: MINUTE_MS, short: "min", one: "minute", many: "minutes" },
	{ under: 2 * DAY_MS, ms: HOUR_MS, short: "h", one: "hour", many: "hours" },
	{ under: 14 * DAY_MS, ms: DAY_MS, short: "d", one: "day", many: "days" },
	{ under: 60 * DAY_MS, ms: 7 * DAY_MS, short: "wk", one: "week", many: "weeks" },
	{ under: 730 * DAY_MS, ms: 30 * DAY_MS, short: "mo", one: "month", many: "months" },
] as const;

function inUnit(ms: number) {
	const unit = UNITS.find(({ under }) => ms < under) ?? YEARS;
	return { unit, count: Math.round(ms / unit.ms) };
}

/**
 * An age or a duration in one unit, as an axis or a figure writes it: "40 min", "5 h", "11 d",
 * "3 wk", "4 mo". One unit, because two ("1 d 3 h") read as precision that a median of a few
 * items does not have. The space does not break.
 */
export function shortDuration(ms: number): string {
	if (ms < MINUTE_MS) {
		return "under 1\u00A0min";
	}
	const { unit, count } = inUnit(ms);
	return `${count}\u00A0${unit.short}`;
}

/** The same age with its unit written out, as it is read aloud: "5 hours". */
export function spokenDuration(ms: number): string {
	if (ms < MINUTE_MS) {
		return "under 1 minute";
	}
	const { unit, count } = inUnit(ms);
	return `${count} ${count === 1 ? unit.one : unit.many}`;
}

export interface AgeScale {
	/** Where an age sits between the start of the axis, 0, and its end, 1. */
	position: (ms: number) => number;
	/** The marks that fall inside the axis. */
	ticks: readonly { ms: number; label: string }[];
}

/**
 * A logarithmic axis for ages: an hour and a day are as far apart as a week and half a year, which
 * is how waiting is felt, and it keeps one item of three months from pressing forty items of this
 * week into one point. It starts at ten minutes and ends at the first mark past the oldest age,
 * and never before a week, so a quiet day does not stretch across the whole strip.
 */
export function ageScale(oldestMs: number): AgeScale {
	const start = 10 * MINUTE_MS;
	const end =
		AGE_TICKS.find((tick) => tick.ms >= Math.max(oldestMs, 7 * DAY_MS))?.ms ??
		Math.max(oldestMs, 365 * DAY_MS);
	const span = Math.log(end) - Math.log(start);
	return {
		position: (ms) =>
			Math.min(1, Math.max(0, (Math.log(Math.max(ms, start)) - Math.log(start)) / span)),
		ticks: AGE_TICKS.filter((tick) => tick.ms <= end),
	};
}

/** The middle value, and the values a quarter and three quarters of the way up. */
export function quartiles(
	values: readonly number[],
): { q1: number; median: number; q3: number } | undefined {
	if (values.length === 0) {
		return undefined;
	}
	const sorted = [...values].sort((a, b) => a - b);
	const at = (share: number) => {
		const index = (sorted.length - 1) * share;
		const low = Math.floor(index);
		const high = Math.ceil(index);
		return (sorted[low] ?? 0) + ((sorted[high] ?? 0) - (sorted[low] ?? 0)) * (index - low);
	};
	return { q1: at(0.25), median: at(0.5), q3: at(0.75) };
}

/** Fewer durations than this have no median: one slow item would be the whole figure. */
export const MIN_FOR_MEDIAN = 5;
