const MINUTE_MS = 60_000;
const HOUR_MS = 60 * MINUTE_MS;
const DAY_MS = 24 * HOUR_MS;

/** The marks of an age axis, each a length a reader says without a calculator. */
export const AGE_TICKS = [
	{ ms: HOUR_MS, label: "1 h" },
	{ ms: DAY_MS, label: "1 d" },
	{ ms: 7 * DAY_MS, label: "1 w" },
	{ ms: 30 * DAY_MS, label: "1 mo" },
	{ ms: 90 * DAY_MS, label: "3 mo" },
	{ ms: 365 * DAY_MS, label: "1 y" },
] as const;

/**
 * An age or a duration in one unit, as an axis or a figure writes it: "40 min", "5 h", "11 d",
 * "4 mo". One unit, because two ("1 d 3 h") read as precision that a median of a few items does not have.
 */
export function shortDuration(ms: number): string {
	if (ms < MINUTE_MS) {
		return "under 1 min";
	}
	if (ms < HOUR_MS) {
		return `${Math.round(ms / MINUTE_MS)} min`;
	}
	if (ms < 2 * DAY_MS) {
		return `${Math.round(ms / HOUR_MS)} h`;
	}
	if (ms < 60 * DAY_MS) {
		return `${Math.round(ms / DAY_MS)} d`;
	}
	if (ms < 730 * DAY_MS) {
		return `${Math.round(ms / (30 * DAY_MS))} mo`;
	}
	return `${Math.round(ms / (365 * DAY_MS))} y`;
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
